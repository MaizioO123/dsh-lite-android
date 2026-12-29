package com.dshlite.preview

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var overlay: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var buttonRow: LinearLayout
    private lateinit var retryButton: Button
    private lateinit var logButton: Button
    private val handler = Handler(Looper.getMainLooper())
    private var loadedUrl: String? = null
    private var extracting = false
    private var startupDark = false
    private val backScript: String by lazy {
        assets.open("back.js").bufferedReader().use { it.readText() }
    }
    private val monitorScript: String by lazy {
        assets.open("monitor.js").bufferedReader().use { it.readText() }
    }

    private val poll = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        startupDark = StartupTheme.isDark(this)
        setTheme(if (startupDark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        applySystemBars()
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        buildUi()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        begin()
    }

    private fun applySystemBars() {
        val bg = if (startupDark) DARK_BG else LIGHT_BG
        window.setBackgroundDrawable(ColorDrawable(bg))
        window.statusBarColor = bg
        window.navigationBarColor = bg
        var flags = window.decorView.systemUiVisibility
        flags = if (startupDark) {
            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        } else {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = FrameLayout(this)

        webView = WebView(this)
        webView.setBackgroundColor(if (startupDark) DARK_BG else LIGHT_BG)
        root.addView(webView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        webView.visibility = View.GONE
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.databaseEnabled = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = true
        webView.settings.javaScriptCanOpenWindowsAutomatically = true
        webView.settings.setSupportMultipleWindows(false)
        webView.settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                val host = runCatching { Uri.parse(url).host }.getOrNull()
                if (host == "127.0.0.1" || host == "localhost") {
                    view.evaluateJavascript(monitorScript, null)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri: Uri = request.url
                val host = uri.host
                if (host == "127.0.0.1" || host == "localhost") return false
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                return true
            }
        }
        webView.webChromeClient = WebChromeClient()
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(if (startupDark) DARK_BG else LIGHT_BG)
        }
        root.addView(overlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val title = TextView(this).apply {
            text = "DSH Lite"
            textSize = 22f
            setTextColor(if (startupDark) DARK_TEXT else LIGHT_TEXT)
            gravity = Gravity.CENTER
        }
        overlay.addView(title)

        statusText = TextView(this).apply {
            text = "准备中…"
            textSize = 15f
            setTextColor(if (startupDark) DARK_SUBTEXT else LIGHT_SUBTEXT)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(16))
        }
        overlay.addView(statusText, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        progress = ProgressBar(this).apply { isIndeterminate = true }
        overlay.addView(progress)

        buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        overlay.addView(buttonRow)

        retryButton = Button(this).apply {
            text = "重试启动"
            setOnClickListener { retry() }
        }
        buttonRow.addView(retryButton)
        logButton = Button(this).apply {
            text = "查看日志"
            setOnClickListener { showLog() }
        }
        buttonRow.addView(logButton)

        val settingsButton = Button(this).apply {
            text = "应用设置"
            setOnClickListener {
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            }
        }
        overlay.addView(settingsButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        setContentView(root)
    }

    private fun begin() {
        if (RuntimeInstaller.isReady(this)) {
            startEngine()
        } else {
            startExtraction()
        }
    }

    private fun startExtraction() {
        if (extracting) return
        extracting = true
        EngineState.phase = "installing"
        overlay.visibility = View.VISIBLE
        progress.visibility = View.VISIBLE
        buttonRow.visibility = View.GONE
        statusText.text = "首次启动：正在解压运行时…"
        val appContext = applicationContext
        Thread({
            try {
                RuntimeInstaller.extractIfNeeded(appContext) { count ->
                    runOnUiThread {
                        if (!isFinishing) statusText.text = "首次启动：正在解压运行时…\n已处理 $count 个文件"
                    }
                }
                runOnUiThread {
                    extracting = false
                    if (!isFinishing) startEngine()
                }
            } catch (e: Throwable) {
                e.printStackTrace()
                runCatching {
                    File(File(filesDir, "logs").apply { mkdirs() }, "extract.log")
                        .appendText("EXTRACT FAILED: ${e.javaClass.name}: ${e.message}\n${e.stackTraceToString()}\n")
                }
                runOnUiThread {
                    extracting = false
                    EngineState.phase = "error"
                    EngineState.error = "解压运行时失败: ${e.javaClass.simpleName}: ${e.message}"
                }
            }
        }, "runtime-extract").start()
    }

    private fun startEngine() {
        if (EngineState.phase != "running" || EngineState.url.isNullOrEmpty()) {
            EngineState.resetForStart()
        }
        val intent = Intent(this, DshService::class.java).setAction(DshService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        if (!isPolling) {
            isPolling = true
            handler.post(poll)
        }
    }

    private var isPolling = false

    private fun retry() {
        loadedUrl = null
        EngineState.url = null
        if (RuntimeInstaller.isReady(this)) {
            startEngine()
        } else {
            startExtraction()
        }
    }

    private fun refreshUi() {
        if (extracting) return
        when (EngineState.phase) {
            "running" -> {
                val url = EngineState.url
                if (url != null) {
                    if (url != loadedUrl) {
                        loadedUrl = url
                        webView.visibility = View.VISIBLE
                        webView.loadUrl(url)
                    }
                    overlay.visibility = View.GONE
                }
            }
            "starting" -> {
                overlay.visibility = View.VISIBLE
                progress.visibility = View.VISIBLE
                buttonRow.visibility = View.GONE
                statusText.text = "正在启动 DSH 引擎…\n（首次启动会创建配置并加载插件，可能需要一点时间）"
            }
            "installing" -> {
                overlay.visibility = View.VISIBLE
                progress.visibility = View.VISIBLE
                buttonRow.visibility = View.GONE
                statusText.text = EngineState.status.ifEmpty { "正在准备运行时…" }
            }
            "error" -> {
                overlay.visibility = View.VISIBLE
                progress.visibility = View.GONE
                buttonRow.visibility = View.VISIBLE
                statusText.text = buildString {
                    append(EngineState.error ?: "启动失败")
                    val tail = readLogTail()
                    if (tail.isNotBlank()) append("\n\n日志末尾：\n").append(tail)
                }
            }
            "stopped" -> {
                overlay.visibility = View.VISIBLE
                progress.visibility = View.GONE
                buttonRow.visibility = View.VISIBLE
                statusText.text = "引擎已停止"
            }
            "idle" -> statusText.text = "准备中…"
        }
    }

    private fun readLogTail(maxChars: Int = 1500): String {
        val file = File(File(filesDir, "logs"), "dsh.log")
        if (!file.isFile) return ""
        return runCatching { file.readText().takeLast(maxChars) }.getOrDefault("")
    }

    private fun showLog() {
        val file = File(File(filesDir, "logs"), "dsh.log")
        val text = runCatching { file.readText().takeLast(12000) }.getOrDefault("（没有日志）")
        AlertDialog.Builder(this)
            .setTitle("运行日志")
            .setMessage(text.ifBlank { "（没有日志）" })
            .setPositiveButton("关闭", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (!isPolling) {
            isPolling = true
            handler.post(poll)
        }
        refreshUi()
    }

    override fun onPause() {
        isPolling = false
        handler.removeCallbacks(poll)
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onBackPressed() {
        if (!::webView.isInitialized || webView.visibility != View.VISIBLE || webView.url == null) {
            moveTaskToBack(true)
            return
        }
        try {
            webView.evaluateJavascript(backScript) { result ->
                // true  -> an in-page layer (dialog, drawer, rightbar, panel, ...) was handled
                // false -> fall back to WebView history, then leave the task
                if (result == "true" || result == "\"true\"") return@evaluateJavascript
                if (isFinishing || isDestroyed) return@evaluateJavascript
                if (webView.canGoBack()) webView.goBack() else moveTaskToBack(true)
            }
        } catch (_: Exception) {
            if (webView.canGoBack()) webView.goBack() else moveTaskToBack(true)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private val DARK_BG = Color.parseColor("#111318")
        private val DARK_TEXT = Color.parseColor("#E6E8EC")
        private val DARK_SUBTEXT = Color.parseColor("#A0A8B5")
        private val LIGHT_BG = Color.WHITE
        private val LIGHT_TEXT = Color.BLACK
        private val LIGHT_SUBTEXT = Color.parseColor("#444444")
    }
}
