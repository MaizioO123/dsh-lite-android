package com.dshlite.preview

/**
 * In-process state shared by the foreground service and the activity.
 * This preview keeps everything in one Android process.
 */
object EngineState {
    @Volatile var phase: String = "idle"
    @Volatile var status: String = ""
    @Volatile var url: String? = null
    @Volatile var error: String? = null
    @Volatile var port: Int = 0

    fun resetForStart() {
        phase = "starting"
        status = "正在启动 DSH 引擎…"
        url = null
        error = null
    }
}
