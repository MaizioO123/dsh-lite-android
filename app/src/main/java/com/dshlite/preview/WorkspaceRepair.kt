package com.dshlite.preview

import com.github.luben.zstd.ZstdInputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

/**
 * Reattach ungrouped Sessions to the Workspace whose default environment's
 * main directory equals the Session header's cwd.
 *
 * This is the in-app equivalent of docs/repair-workspace.mjs and keeps the
 * same conservative rules:
 *
 *  - only sessions that are not archived, not already accounted by any
 *    Workspace and not blank are considered;
 *  - a session is attached only to the first Workspace (in display order)
 *    whose main directory matches the header cwd;
 *  - only `workspace.json` membership and `updatedAt` change. Session logs,
 *    titles and archive state are never touched;
 *  - apply refuses to write if workspace.json changed after the preview,
 *    writes a timestamped backup first, replaces the file atomically and
 *    verifies the result, restoring the original on failure.
 *
 * `.zstd` session logs are decoded with zstd-jni. Only the header line and
 * the presence of any further non-empty line are read, so large logs are not
 * decompressed into memory.
 */
object WorkspaceRepair {
    private const val MAX_WORKSPACE_BYTES = 16L * 1024 * 1024
    private const val MAX_HEADER_BYTES = 1024 * 1024

    enum class SkipReason(val label: String) {
        ARCHIVED("已归档"),
        ALREADY_GROUPED("已属于 Workspace"),
        BLANK("空会话"),
        NO_SESSION_LOG("缺少会话日志"),
        NO_MATCHING_WORKSPACE("cwd 未匹配 Workspace"),
        INVALID_HEADER("会话头无效"),
        READ_ERROR("读取失败"),
    }

    data class Skip(val sessionId: String, val reason: SkipReason, val detail: String? = null)

    data class Match(
        val sessionId: String,
        val workspaceId: String,
        val workspaceTitle: String,
        val cwd: String,
    )

    data class Plan(
        val workspaceFile: File,
        val fileSha256: String,
        val matches: List<Match>,
        val skipped: List<Skip>,
    ) {
        val hasChanges: Boolean get() = matches.isNotEmpty()

        fun skipCounts(): Map<SkipReason, Int> =
            skipped.groupingBy { it.reason }.eachCount().toSortedMap(compareBy { it.ordinal })
    }

    data class Applied(val applied: List<Match>, val backup: File)

    fun workspaceFile(dshDir: File): File = File(dshDir, "storages/workspace.json")

    /**
     * Read-only scan. Never writes anything; throws if workspace.json is
     * missing, too large or not valid JSON.
     */
    fun plan(dshDir: File): Plan {
        val file = workspaceFile(dshDir)
        val raw = readWorkspaceBytes(file)
        val doc = parseWorkspace(raw, file)
        val tables = doc.optJSONObject("tables") ?: JSONObject()
        val workspaces = tables.optJSONObject("workspaces") ?: JSONObject()
        val environments = tables.optJSONObject("environments") ?: JSONObject()
        val global = doc.optJSONObject("global") ?: JSONObject()
        val archived = stringSet(global.optJSONArray("archivedSessionIds"))
        val accounted = HashSet<String>()
        val keys = workspaces.keys()
        while (keys.hasNext()) {
            val record = workspaces.optJSONObject(keys.next()) ?: continue
            accounted += stringSet(record.optJSONArray("sessionIds"))
        }
        val order = global.optJSONArray("workspaceIds")

        val matches = ArrayList<Match>()
        val skipped = ArrayList<Skip>()
        val sessionsRoot = File(dshDir, "sessions")
        val projects = sessionsRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            ?: emptyList()
        for (project in projects) {
            val dirs = project.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("session-") }
                ?.sortedBy { it.name }
                ?: continue
            for (dir in dirs) {
                val id = dir.name
                if (id in archived) {
                    skipped += Skip(id, SkipReason.ARCHIVED)
                    continue
                }
                if (id in accounted) {
                    skipped += Skip(id, SkipReason.ALREADY_GROUPED)
                    continue
                }
                when (val probe = probeSession(dir)) {
                    is Probe.NoLog -> skipped += Skip(id, SkipReason.NO_SESSION_LOG)
                    is Probe.Blank -> skipped += Skip(id, SkipReason.BLANK)
                    is Probe.Invalid -> skipped += Skip(id, SkipReason.INVALID_HEADER, probe.detail)
                    is Probe.Failed -> skipped += Skip(id, SkipReason.READ_ERROR, probe.detail)
                    is Probe.Header -> {
                        val owner = workspaceForCwd(order, workspaces, environments, probe.cwd)
                        if (owner == null) {
                            skipped += Skip(id, SkipReason.NO_MATCHING_WORKSPACE, probe.cwd)
                        } else {
                            matches += Match(id, owner.first, owner.second, probe.cwd)
                        }
                    }
                }
            }
        }
        return Plan(file, sha256(raw), matches, skipped)
    }

    /**
     * Apply a previously previewed plan. The file must still have the same
     * SHA-256 as during planning, otherwise nothing is written.
     */
    fun apply(plan: Plan): Applied {
        if (!plan.hasChanges) throw IllegalStateException("没有需要修复的会话")
        val file = plan.workspaceFile
        val raw = readWorkspaceBytes(file)
        if (sha256(raw) != plan.fileSha256) {
            throw IllegalStateException("workspace.json 在预览后发生了变化，请重新预览")
        }
        val doc = parseWorkspace(raw, file)
        val tables = doc.optJSONObject("tables")
            ?: throw IllegalStateException("workspace.json 结构异常：缺少 tables")
        val workspaces = tables.optJSONObject("workspaces")
            ?: throw IllegalStateException("workspace.json 结构异常：缺少 workspaces")
        val global = doc.optJSONObject("global") ?: JSONObject()
        val archived = stringSet(global.optJSONArray("archivedSessionIds"))
        val accounted = HashSet<String>()
        val keys = workspaces.keys()
        while (keys.hasNext()) {
            val record = workspaces.optJSONObject(keys.next()) ?: continue
            accounted += stringSet(record.optJSONArray("sessionIds"))
        }

        val now = Instant.now().toString()
        for (match in plan.matches) {
            if (match.sessionId in archived) {
                throw IllegalStateException("会话 ${match.sessionId} 已归档，请重新预览")
            }
            if (match.sessionId in accounted) {
                throw IllegalStateException("会话 ${match.sessionId} 已属于某个 Workspace，请重新预览")
            }
            val record = workspaces.optJSONObject(match.workspaceId)
                ?: throw IllegalStateException("Workspace ${match.workspaceId} 已不存在，请重新预览")
            val existing = record.optJSONArray("sessionIds") ?: JSONArray()
            val updated = JSONArray()
            updated.put(match.sessionId)
            for (i in 0 until existing.length()) updated.put(existing.optString(i))
            record.put("sessionIds", updated)
            record.put("updatedAt", now)
            accounted += match.sessionId
        }

        val bytes = (doc.toString(2) + "\n").toByteArray(Charsets.UTF_8)
        val backup = writeBackup(file, raw)
        atomicReplace(file, bytes)
        try {
            val check = parseWorkspace(Files.readAllBytes(file.toPath()), file)
            val checkWorkspaces = check.optJSONObject("tables")?.optJSONObject("workspaces")
                ?: throw IllegalStateException("workspace.json 结构异常")
            for (match in plan.matches) {
                val ids = checkWorkspaces.optJSONObject(match.workspaceId)?.optJSONArray("sessionIds")
                if (ids == null || !arrayContains(ids, match.sessionId)) {
                    throw IllegalStateException("写入后未找到会话 ${match.sessionId}")
                }
            }
        } catch (e: Throwable) {
            val restored = runCatching { atomicReplace(file, raw) }.isSuccess
            val state = if (restored) {
                "已恢复原 workspace.json"
            } else {
                "自动恢复失败，请用备份 ${backup.name} 手动恢复"
            }
            throw IllegalStateException(
                "写入校验失败，$state：${e.message ?: e.javaClass.simpleName}",
                e,
            )
        }
        return Applied(plan.matches, backup)
    }

    // ---- session log probing ----

    private sealed interface Probe {
        object NoLog : Probe
        object Blank : Probe
        data class Invalid(val detail: String) : Probe
        data class Failed(val detail: String) : Probe
        data class Header(val cwd: String) : Probe
    }

    private fun probeSession(dir: File): Probe {
        val log = listOf("session.v4.jsonl.zstd", "session.v4.jsonl")
            .map { File(dir, it) }
            .firstOrNull { it.exists() }
            ?: return Probe.NoLog
        return try {
            FileInputStream(log).use { raw ->
                val stream: InputStream =
                    if (log.name.endsWith(".zstd")) ZstdInputStream(raw) else raw
                BufferedInputStream(stream, 64 * 1024).use { input ->
                    val header = readFirstNonEmptyLine(input)
                        ?: return Probe.Invalid("会话日志为空")
                    val cwd = try {
                        JSONObject(header).optString("cwd", "")
                    } catch (e: JSONException) {
                        return Probe.Invalid("会话头不是 JSON：${e.message}")
                    }
                    if (cwd.isEmpty()) return Probe.Invalid("会话头缺少 cwd")
                    if (!hasAnotherNonEmptyLine(input)) return Probe.Blank
                    Probe.Header(cwd)
                }
            }
        } catch (e: Throwable) {
            Probe.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** First line with length > 0 after splitting on '\n', matching the JS tool. */
    private fun readFirstNonEmptyLine(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (line.size() == 0) null else line.toString(Charsets.UTF_8.name())
            if (b == '\n'.code) {
                if (line.size() == 0) continue
                return line.toString(Charsets.UTF_8.name())
            }
            if (line.size() >= MAX_HEADER_BYTES) {
                throw IOException("会话头超过 ${MAX_HEADER_BYTES / 1024} KB")
            }
            line.write(b)
        }
    }

    /** True when any further non-empty line exists (same rule as the JS tool). */
    private fun hasAnotherNonEmptyLine(input: InputStream): Boolean {
        var skippedNewlines = 0
        while (true) {
            val b = input.read()
            if (b < 0) return false
            if (b != '\n'.code) return true
            if (++skippedNewlines > MAX_HEADER_BYTES) return true
        }
    }

    // ---- workspace.json helpers ----

    private fun readWorkspaceBytes(file: File): ByteArray {
        if (!file.isFile) {
            throw IllegalStateException("找不到 ${file.absolutePath}，DSH 可能尚未初始化")
        }
        if (file.length() > MAX_WORKSPACE_BYTES) {
            throw IllegalStateException("workspace.json 过大（${file.length()} 字节），拒绝处理")
        }
        return file.readBytes()
    }

    private fun parseWorkspace(raw: ByteArray, file: File): JSONObject =
        try {
            JSONObject(String(raw, Charsets.UTF_8))
        } catch (e: JSONException) {
            throw IllegalStateException("无法解析 ${file.name}：${e.message}", e)
        }

    private fun stringSet(array: JSONArray?): HashSet<String> {
        val result = HashSet<String>()
        if (array == null) return result
        for (i in 0 until array.length()) {
            val value = array.optString(i, "")
            if (value.isNotEmpty()) result += value
        }
        return result
    }

    private fun arrayContains(array: JSONArray, value: String): Boolean {
        for (i in 0 until array.length()) {
            if (array.optString(i, "") == value) return true
        }
        return false
    }

    private fun workspaceForCwd(
        order: JSONArray?,
        workspaces: JSONObject,
        environments: JSONObject,
        cwd: String,
    ): Pair<String, String>? {
        if (order == null) return null
        for (i in 0 until order.length()) {
            val id = order.optString(i, "")
            if (id.isEmpty()) continue
            val record = workspaces.optJSONObject(id) ?: continue
            val envId = record.optString("defaultEnvironmentId", "")
            val env = environments.optJSONObject(envId) ?: continue
            val resources = env.optJSONArray("resources") ?: continue
            val path = resources.optJSONObject(0)?.optString("path", "") ?: ""
            if (path == cwd) return id to record.optString("title", "")
        }
        return null
    }

    // ---- atomic write ----

    private fun sha256(raw: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun writeBackup(file: File, raw: ByteArray): File {
        val parent = file.parentFile ?: throw IllegalStateException("workspace.json 没有父目录")
        val stamp = Instant.now().toString().replace(':', '-').replace('.', '-')
        var backup = File(parent, "${file.name}.bak-$stamp")
        var index = 1
        while (backup.exists()) {
            backup = File(parent, "${file.name}.bak-$stamp-${index++}")
        }
        FileOutputStream(backup).use { out ->
            out.write(raw)
            out.flush()
            out.fd.sync()
        }
        return backup
    }

    private fun atomicReplace(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: throw IllegalStateException("workspace.json 没有父目录")
        val tmp = File(parent, "${target.name}.tmp-${UUID.randomUUID()}")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }
}
