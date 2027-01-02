package com.dshlite.preview

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class UpdateApkInspection(
    val valid: Boolean,
    val packageName: String?,
    val versionCode: Int,
    val versionName: String?,
    val signatureMatches: Boolean?,
)

sealed interface UpdateInstallStart {
    object Started : UpdateInstallStart
    object NeedsPermission : UpdateInstallStart
    data class Failed(val message: String) : UpdateInstallStart
}

/**
 * APK checks and PackageInstaller session installation. No FileProvider is
 * needed: the APK is streamed straight into a system install session, and the
 * system's own confirmation dialog remains the final user confirmation.
 */
object UpdateInstaller {
    private const val TAG = "DshUpdate"
    private const val SESSION_APK = "base.apk"

    fun canRequestInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context): Boolean = runCatching {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    fun inspect(context: Context, apk: File): UpdateApkInspection {
        val info = archiveInfo(context, apk)
            ?: return UpdateApkInspection(false, null, 0, null, null)
        val installed = runCatching {
            context.packageManager.getPackageInfo(
                context.packageName,
                if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                else PackageManager.GET_SIGNATURES,
            )
        }.getOrNull()
        val archiveSigners = signaturesOf(info)
        val installedSigners = installed?.let(::signaturesOf)
        val matches = if (archiveSigners == null || installedSigners == null) {
            null
        } else {
            archiveSigners == installedSigners
        }
        return UpdateApkInspection(
            valid = true,
            packageName = info.packageName,
            versionCode = versionCodeOf(info),
            versionName = info.versionName,
            signatureMatches = matches,
        )
    }

    fun install(context: Context, apk: File): UpdateInstallStart {
        if (!canRequestInstalls(context)) return UpdateInstallStart.NeedsPermission
        if (!apk.isFile) return UpdateInstallStart.Failed("更新包不存在")
        val installer = context.packageManager.packageInstaller
            ?: return UpdateInstallStart.Failed("系统安装服务不可用")
        val sessionId = try {
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setSize(apk.length())
            }
            installer.createSession(params)
        } catch (e: Throwable) {
            Log.w(TAG, "create install session failed: ${e.javaClass.simpleName}")
            return UpdateInstallStart.Failed("无法创建系统安装会话")
        }
        val session = try {
            installer.openSession(sessionId)
        } catch (e: Throwable) {
            runCatching { installer.abandonSession(sessionId) }
            Log.w(TAG, "open install session failed: ${e.javaClass.simpleName}")
            return UpdateInstallStart.Failed("无法打开系统安装会话")
        }
        try {
            FileInputStream(apk).use { input ->
                session.openWrite(SESSION_APK, 0, apk.length()).use { out ->
                    input.copyTo(out, 256 * 1024)
                    session.fsync(out)
                }
            }
            val intent = Intent(context, UpdateInstallReceiver::class.java)
                .setPackage(context.packageName)
            val mutableFlag = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(
                context,
                sessionId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag,
            )
            session.commit(pending.intentSender)
            return UpdateInstallStart.Started
        } catch (e: Throwable) {
            runCatching { installer.abandonSession(sessionId) }
            Log.w(TAG, "install session failed: ${e.javaClass.simpleName}")
            return UpdateInstallStart.Failed("无法启动系统安装器")
        } finally {
            runCatching { session.close() }
        }
    }

    private fun archiveInfo(context: Context, apk: File): PackageInfo? {
        val pm = context.packageManager
        val path = apk.absolutePath
        @Suppress("DEPRECATION")
        val legacyFlags = PackageManager.GET_SIGNATURES
        if (Build.VERSION.SDK_INT >= 28) {
            val signing = runCatching {
                pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
            }.getOrNull()
            if (signing != null && signaturesOf(signing) != null) return signing
        }
        return runCatching { pm.getPackageArchiveInfo(path, legacyFlags) }.getOrNull()
    }

    private fun versionCodeOf(info: PackageInfo): Int =
        if (Build.VERSION.SDK_INT >= 28) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }

    private fun signaturesOf(info: PackageInfo): Set<String>? {
        val signatures: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) {
            val signing = info.signingInfo
            when {
                signing == null -> {
                    @Suppress("DEPRECATION")
                    info.signatures
                }
                signing.apkContentsSigners != null -> signing.apkContentsSigners
                else -> signing.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        return signatures
            ?.takeIf { it.isNotEmpty() }
            ?.map { sha256(it.toByteArray()) }
            ?.toSet()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/** Receives PackageInstaller status callbacks and launches the system confirm UI. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
            }
            if (confirm != null) {
                runCatching {
                    context.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure {
                    Log.w("DshUpdate", "cannot launch system installer: ${it.javaClass.simpleName}")
                }
            }
            return
        }
        if (status == PackageInstaller.STATUS_SUCCESS) {
            UpdatePrefs.downloadedPath(context)?.let { path ->
                runCatching { File(path).delete() }
            }
            UpdatePrefs.clearDownloaded(context)
            return
        }
        // Cancelled or failed: keep the verified APK for a manual retry, but
        // do not auto-launch the installer again on the next resume.
        UpdatePrefs.setPendingInstallArmed(context, false)
        UpdatePrefs.setPendingPermission(context, false)
    }
}
