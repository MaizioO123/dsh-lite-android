package com.dshlite.preview

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.webkit.ValueCallback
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
import android.widget.Toast
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLDecoder
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var overlay: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var overlayTitle: TextView
    private lateinit var progress: ProgressBar
    private lateinit var buttonRow: LinearLayout
    private lateinit var retryButton: Button
    private lateinit var logButton: Button
    private var settingsFab: View? = null
    private val handler = Handler(Looper.getMainLooper())
    private var loadedUrl: String? = null
    private var extracting = false
    private var startupDark = false
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    @Volatile private var pendingDownload: PendingDownload? = null
    @Volatile private var pendingDownloadDest: Uri? = null
    private var blobOutputStream: FileOutputStream? = null
    @Volatile private var blobTempFile: File? = null
    @Volatile private var blobBytes: Long = 0
    private data class PendingDownload(
        val url: String,
        val mime: String,
        val fileName: String,
        val userAgent: String?,
    )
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
        ControlGuard.ensureInitialized(this)
        AccessibilityKeeper.checkInBackground(this)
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
        webView.addJavascriptInterface(DownloadBridge(), "DSHLiteDownload")
        webView.addJavascriptInterface(ThemeBridge(), "DSHLiteUI")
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
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?,
            ): Boolean = onShowFileChooserInternal(callback, params)
        }
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            onDownloadRequested(url, userAgent, contentDisposition, mimeType)
        }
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

        overlayTitle = TextView(this).apply {
            text = "DSH Lite"
            textSize = 22f
            setTextColor(if (startupDark) DARK_TEXT else LIGHT_TEXT)
            gravity = Gravity.CENTER
        }
        overlay.addView(overlayTitle)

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

        // Keep a small draggable entry to the native settings page visible above
        // the official Web UI; the loading overlay already has its own button.
        val fab = TextView(this).apply {
            text = "⚙ 设置"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(if (startupDark) DARK_TEXT else LIGHT_TEXT)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(if (startupDark) 0xCC20242C.toInt() else 0xCCFFFFFF.toInt())
                setStroke(dp(1), if (startupDark) 0xFF3A404C.toInt() else 0xFFD0D4DA.toInt())
            }
            elevation = dp(4).toFloat()
            alpha = 0.9f
            contentDescription = "打开 DSH Lite 设置"
        }
        settingsFab = fab
        root.addView(fab, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        fab.post {
            fab.x = (root.width - fab.width - dp(10)).coerceAtLeast(0).toFloat()
            fab.y = dp(88).toFloat()
        }
        fab.setOnClickListener {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        }
        fab.setOnTouchListener(object : View.OnTouchListener {
            private var startRawX = 0f
            private var startRawY = 0f
            private var startX = 0f
            private var startY = 0f
            private var dragging = false
            private val slop = ViewConfiguration.get(this@MainActivity).scaledTouchSlop

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startRawX = event.rawX
                        startRawY = event.rawY
                        startX = v.x
                        startY = v.y
                        dragging = false
                        v.alpha = 1f
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - startRawX
                        val dy = event.rawY - startRawY
                        if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                        if (dragging) {
                            v.x = (startX + dx).coerceIn(0f, (root.width - v.width).coerceAtLeast(0).toFloat())
                            v.y = (startY + dy).coerceIn(0f, (root.height - v.height).coerceAtLeast(0).toFloat())
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.alpha = 0.9f
                        if (!dragging) v.performClick()
                    }
                }
                return true
            }
        })
        fab.visibility = View.GONE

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
                // Move legacy user data out of the runtime before a switch can replace it.
                UserData.ensureMigrated(appContext)
                RuntimeInstaller.extractIfNeeded(appContext, onEntries = { count ->
                    runOnUiThread {
                        if (!isFinishing) statusText.text = "首次启动：正在解压运行时…\n已处理 $count 个文件"
                    }
                })
                UserData.ensureMigrated(appContext)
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
                val base = EngineState.status.ifEmpty { "正在启动 DSH 引擎…" }
                statusText.text = if (base.contains("正在启动 DSH 引擎")) {
                    base + "\n（首次启动会创建配置并加载插件，可能需要一点时间）"
                } else {
                    base
                }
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
        settingsFab?.visibility = if (overlay.visibility == View.GONE) View.VISIBLE else View.GONE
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

    // ---- WebView file upload ----

    private fun onShowFileChooserInternal(
        callback: ValueCallback<Array<Uri>>?,
        params: WebChromeClient.FileChooserParams?,
    ): Boolean {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = callback
        return try {
            startActivityForResult(buildFileChooserIntent(params), REQUEST_FILE_CHOOSER)
            true
        } catch (_: Exception) {
            filePathCallback = null
            callback?.onReceiveValue(null)
            Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun buildFileChooserIntent(params: WebChromeClient.FileChooserParams?): Intent {
        val mimeTypes = LinkedHashSet<String>()
        var allowAll = false
        val accept = params?.acceptTypes ?: emptyArray()
        for (raw in accept) {
            for (part in raw.split(',')) {
                val t = part.trim().lowercase(Locale.ROOT)
                if (t.isEmpty()) continue
                if (t == "*/*") {
                    allowAll = true
                    continue
                }
                if (t.contains('/')) {
                    mimeTypes.add(t)
                    continue
                }
                if (t.startsWith(".")) {
                    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(t.substring(1))
                    if (mime != null) mimeTypes.add(mime) else allowAll = true
                } else {
                    allowAll = true
                }
            }
        }
        return Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            if (params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            type = "*/*"
            if (!allowAll && mimeTypes.isNotEmpty()) {
                putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
            }
        }
    }

    // ---- WebView file download ----

    private fun onDownloadRequested(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        if (DownloadService.isActive() || pendingDownload != null || pendingDownloadDest != null) {
            Toast.makeText(this, "请先完成当前下载", Toast.LENGTH_SHORT).show()
            return
        }
        webView.evaluateJavascript("(window.__dshLiteDownloadName || '')") { raw ->
            webView.evaluateJavascript("window.__dshLiteDownloadName = '';", null)
            beginSaveDialog(url, userAgent, contentDisposition, mimeType, parseJsString(raw))
        }
    }

    private fun parseJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return try {
            JSONTokener(raw).nextValue() as? String ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun beginSaveDialog(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        jsName: String,
    ) {
        val inline = url.startsWith("blob:", true) || url.startsWith("data:", true)
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val rawName = when {
            inline && jsName.isNotBlank() -> jsName
            guessed.isNotBlank() -> guessed
            else -> "download"
        }
        val fileName = FileNames.sanitize(rawName).ifBlank { "download" }
        val mime = resolveMime(url, mimeType, fileName)
        pendingDownload = PendingDownload(url, mime, fileName, userAgent)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        try {
            startActivityForResult(intent, REQUEST_CREATE_DOCUMENT)
        } catch (_: Exception) {
            pendingDownload = null
            Toast.makeText(this, "无法打开保存位置选择器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolveMime(url: String, mimeType: String?, fileName: String): String {
        val fromType = mimeType?.substringBefore(';')?.trim().orEmpty()
        if (fromType.isNotEmpty() && fromType != "*/*") return fromType
        if (url.startsWith("data:", true)) {
            val meta = url.substringAfter("data:").substringBefore(',')
            val dataMime = meta.substringBefore(';').trim()
            if (dataMime.isNotEmpty()) return dataMime
        }
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isNotEmpty()) {
            val guessed = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            if (!guessed.isNullOrBlank()) return guessed
        }
        return "application/octet-stream"
    }

    private fun startDownload(pending: PendingDownload, dest: Uri) {
        val url = pending.url
        when {
            url.startsWith("blob:", true) -> startBlobPrepare(pending, dest)
            url.startsWith("data:", true) -> startDataUrlPrepare(pending, dest)
            url.startsWith("http://", true) || url.startsWith("https://", true) -> {
                val cookie = CookieManager.getInstance().getCookie(url)
                if (startDownloadService("http", url, null, dest, pending, cookie)) {
                    clearDownloadState()
                }
            }
            url.startsWith("content:", true) -> {
                if (startDownloadService("content", url, null, dest, pending, null)) {
                    clearDownloadState()
                }
            }
            else -> {
                clearDownloadState()
                Toast.makeText(this, "不支持的下载地址", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startDownloadService(
        sourceType: String,
        url: String?,
        filePath: String?,
        dest: Uri,
        pending: PendingDownload,
        cookie: String?,
    ): Boolean {
        val intent = Intent(this, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START
            putExtra(DownloadService.EXTRA_SOURCE_TYPE, sourceType)
            putExtra(DownloadService.EXTRA_URL, url)
            putExtra(DownloadService.EXTRA_FILE_PATH, filePath)
            putExtra(DownloadService.EXTRA_DEST, dest.toString())
            putExtra(DownloadService.EXTRA_NAME, pending.fileName)
            putExtra(DownloadService.EXTRA_MIME, pending.mime)
            putExtra(DownloadService.EXTRA_USER_AGENT, pending.userAgent)
            putExtra(DownloadService.EXTRA_COOKIE, cookie)
        }
        return try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            true
        } catch (e: Exception) {
            FileUris.delete(applicationContext, dest)
            Toast.makeText(this, "无法开始下载：${e.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun newTempDownloadFile(): File {
        val dir = File(cacheDir, "downloads").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 24 * 3600_000L
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) runCatching { f.delete() }
        }
        return File(dir, "dl-${System.currentTimeMillis()}-${System.nanoTime()}.part")
    }

    private fun startBlobPrepare(pending: PendingDownload, dest: Uri) {
        val temp = newTempDownloadFile()
        blobTempFile = temp
        blobBytes = 0
        try {
            blobOutputStream = FileOutputStream(temp)
        } catch (e: Exception) {
            blobTempFile = null
            clearDownloadState()
            FileUris.delete(applicationContext, dest)
            Toast.makeText(this, "下载失败：${e.message ?: "无法创建临时文件"}", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "正在准备下载：${pending.fileName}", Toast.LENGTH_SHORT).show()
        fetchBlobChunked(pending.url)
    }

    private fun fetchBlobChunked(url: String) {
        val js = """
            (function(){
              var url = ${JSONObject.quote(url)};
              var CHUNK = 1024 * 1024;
              fetch(url).then(function(r){
                if (!r.ok) throw new Error('HTTP ' + r.status);
                return r.blob();
              }).then(function(b){
                var offset = 0;
                function next(){
                  if (offset >= b.size) {
                    if (window.DSHLiteDownload) window.DSHLiteDownload.finishBlob();
                    return;
                  }
                  var end = Math.min(offset + CHUNK, b.size);
                  var reader = new FileReader();
                  reader.onload = function(){
                    var dataUrl = String(reader.result || '');
                    var comma = dataUrl.indexOf(',');
                    var b64 = comma >= 0 ? dataUrl.substring(comma + 1) : '';
                    var keep = true;
                    try { keep = window.DSHLiteDownload.appendBlobChunk(b64); } catch (e) { keep = false; }
                    if (!keep) {
                      if (window.DSHLiteDownload) window.DSHLiteDownload.failBlob('写入临时文件失败');
                      return;
                    }
                    offset = end;
                    next();
                  };
                  reader.onerror = function(){
                    if (window.DSHLiteDownload) window.DSHLiteDownload.failBlob('读取文件失败');
                  };
                  reader.readAsDataURL(b.slice(offset, end));
                }
                next();
              }).catch(function(e){
                if (window.DSHLiteDownload) window.DSHLiteDownload.failBlob(String(e && e.message || e));
              });
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun startDataUrlPrepare(pending: PendingDownload, dest: Uri) {
        Toast.makeText(this, "正在准备下载：${pending.fileName}", Toast.LENGTH_SHORT).show()
        Thread({
            val temp = newTempDownloadFile()
            try {
                val url = pending.url
                val comma = url.indexOf(',')
                if (comma < 0) throw IllegalStateException("无效的数据地址")
                val meta = url.substring(5, comma)
                val payloadStart = comma + 1
                FileOutputStream(temp).use { out ->
                    if (meta.contains(";base64", ignoreCase = true)) {
                        val step = 4 * 8192
                        var i = payloadStart
                        while (i < url.length) {
                            val end = minOf(i + step, url.length)
                            out.write(Base64.decode(url.substring(i, end), Base64.DEFAULT))
                            i = end
                        }
                    } else {
                        val decoded = URLDecoder.decode(
                            url.substring(payloadStart).replace("+", "%2B"), "UTF-8"
                        )
                        out.write(decoded.toByteArray(Charsets.UTF_8))
                    }
                }
                runOnUiThread {
                    val pendingNow = pendingDownload
                    val destNow = pendingDownloadDest
                    if (pendingNow == null || destNow == null) {
                        runCatching { temp.delete() }
                        return@runOnUiThread
                    }
                    if (!startDownloadService("file", null, temp.absolutePath, destNow, pendingNow, null)) {
                        runCatching { temp.delete() }
                    }
                    clearDownloadState()
                }
            } catch (e: Exception) {
                runCatching { temp.delete() }
                val destNow = pendingDownloadDest
                if (destNow != null) {
                    FileUris.delete(applicationContext, destNow)
                }
                runOnUiThread {
                    clearDownloadState()
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, "下载失败：${e.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }, "data-url-prepare").start()
    }

    private fun failInlinePrepare(message: String) {
        val out = blobOutputStream
        blobOutputStream = null
        runCatching { out?.close() }
        val temp = blobTempFile
        blobTempFile = null
        runCatching { temp?.delete() }
        val dest = pendingDownloadDest
        if (dest != null) FileUris.delete(applicationContext, dest)
        blobBytes = 0
        clearDownloadState()
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                Toast.makeText(this, "下载失败：${message.ifBlank { "未知错误" }}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun clearDownloadState() {
        pendingDownload = null
        pendingDownloadDest = null
    }

    private inner class DownloadBridge {
        @JavascriptInterface
        fun appendBlobChunk(base64: String): Boolean {
            val out = blobOutputStream ?: return false
            return try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                out.write(bytes)
                blobBytes += bytes.size
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun finishBlob() {
            val out = blobOutputStream
            blobOutputStream = null
            runCatching { out?.close() }
            val pending = pendingDownload
            val dest = pendingDownloadDest
            val temp = blobTempFile
            blobTempFile = null
            blobBytes = 0
            if (pending == null || dest == null || temp == null || !temp.isFile) {
                failInlinePrepare("下载准备失败")
                return
            }
            runOnUiThread {
                val started = startDownloadService("file", null, temp.absolutePath, dest, pending, null)
                if (!started) runCatching { temp.delete() }
                clearDownloadState()
            }
        }

        @JavascriptInterface
        fun failBlob(message: String) {
            failInlinePrepare(message)
        }
    }

    private inner class ThemeBridge {
        @JavascriptInterface
        fun setDark(dark: Boolean) {
            runOnUiThread {
                if (startupDark == dark) return@runOnUiThread
                startupDark = dark
                applySystemBars()
                val bg = if (dark) DARK_BG else LIGHT_BG
                if (::webView.isInitialized) webView.setBackgroundColor(bg)
                if (::overlay.isInitialized) overlay.setBackgroundColor(bg)
                if (::overlayTitle.isInitialized) overlayTitle.setTextColor(if (dark) DARK_TEXT else LIGHT_TEXT)
                if (::statusText.isInitialized) statusText.setTextColor(if (dark) DARK_SUBTEXT else LIGHT_SUBTEXT)
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_FILE_CHOOSER -> {
                val callback = filePathCallback
                filePathCallback = null
                val results: Array<Uri>? = if (resultCode == RESULT_OK) {
                    val clip = data?.clipData
                    if (clip != null) {
                        val list = ArrayList<Uri>()
                        for (i in 0 until clip.itemCount) {
                            clip.getItemAt(i)?.uri?.let { list.add(it) }
                        }
                        if (list.isEmpty()) null else list.toTypedArray()
                    } else {
                        data?.data?.let { arrayOf(it) }
                    }
                } else {
                    null
                }
                callback?.onReceiveValue(results)
            }
            REQUEST_CREATE_DOCUMENT -> {
                val pending = pendingDownload
                val dest = data?.data
                if (resultCode != RESULT_OK || pending == null || dest == null) {
                    clearDownloadState()
                    return
                }
                pendingDownloadDest = dest
                startDownload(pending, dest)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isPolling) {
            isPolling = true
            handler.post(poll)
        }
        refreshUi()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post {
            if (::webView.isInitialized) webView.requestLayout()
        }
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
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_FILE_CHOOSER = 1001
        private const val REQUEST_CREATE_DOCUMENT = 1002
        private val DARK_BG = Color.parseColor("#111318")
        private val DARK_TEXT = Color.parseColor("#E6E8EC")
        private val DARK_SUBTEXT = Color.parseColor("#A0A8B5")
        private val LIGHT_BG = Color.WHITE
        private val LIGHT_TEXT = Color.BLACK
        private val LIGHT_SUBTEXT = Color.parseColor("#444444")
    }
}
