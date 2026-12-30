package com.dshlite.preview

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Headless share target: shared files and text are copied into
 * userdata/workspace/Inbox, then the normal DSH Lite UI is opened. The engine
 * does not need to be running to receive shared content.
 */
class ShareImportActivity : Activity() {
    private val running = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!running.compareAndSet(false, true)) {
            finish()
            return
        }
        Thread({
            var message: String
            try {
                UserData.ensureMigrated(applicationContext)
                val inbox = File(UserData.workspaceDir(applicationContext), "Inbox")
                val result = WorkspaceFiles.importShared(applicationContext, intent, inbox)
                message = if (result.imported == 0) {
                    if (result.firstError != null) "分享内容导入失败：${result.firstError}"
                    else "没有可导入的分享内容"
                } else {
                    "已导入到工作区 Inbox：${result.imported} 个文件" +
                        if (result.skipped > 0) "，跳过 ${result.skipped} 个" else ""
                }
            } catch (e: Throwable) {
                message = "分享内容导入失败：${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread {
                if (!isFinishing) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
                finish()
            }
        }, "dsh-share-import").start()
    }
}
