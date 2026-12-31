package com.sproot.manager.ui.pages

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import com.sproot.manager.core.ApdClient
import com.sproot.manager.core.AppLog
import com.sproot.manager.core.SecretStore
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicLong

@SuppressLint("SetJavaScriptEnabled")
class ModuleWebUiActivity : ComponentActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var webView: WebView
    private lateinit var statusView: TextView
    private var moduleId: String = ""
    private var moduleName: String = ""
    private var superKey: String? = null
    private val fetchCounter = AtomicLong(0)
    @Volatile private var sessionReady: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        moduleId = intent.getStringExtra(EXTRA_MODULE_ID).orEmpty()
        moduleName = intent.getStringExtra(EXTRA_MODULE_NAME).orEmpty().ifBlank { moduleId }
        if (!MODULE_ID_REGEX.matches(moduleId)) {
            Toast.makeText(this, "模块 id 非法，无法打开 WebUI", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        superKey = runCatching { SecretStore.get(this).readRootKey() }.getOrNull()

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFF3F4F6.toInt())
            val padH = (16 * resources.displayMetrics.density).toInt()
            val padV = (10 * resources.displayMetrics.density).toInt()
            setPadding(padH, padV, padH, padV)
        }
        val backBtn = TextView(this).apply {
            text = "← 返回"
            textSize = 16f
            setTextColor(0xFF111111.toInt())
            setPadding(0, 0, 24, 0)
            setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        val titleView = TextView(this).apply {
            text = "$moduleName · WebUI"
            textSize = 17f
            setTextColor(0xFF111111.toInt())
            maxLines = 1
        }
        val refreshBtn = TextView(this).apply {
            text = "刷新"
            textSize = 14f
            setTextColor(0xFF1B6EF3.toInt())
            setPadding(16, 0, 0, 0)
            setOnClickListener {
                statusView.text = "正在重新同步模块文件…"
                statusView.visibility = android.view.View.VISIBLE
                prepareSession()
            }
        }
        topBar.addView(backBtn)
        topBar.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(refreshBtn)

        statusView = TextView(this).apply {
            text = "正在加载模块 WebUI…"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFF444444.toInt())
            visibility = android.view.View.VISIBLE
        }
        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
            )
        }

        rootLayout.addView(topBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        rootLayout.addView(statusView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (44 * resources.displayMetrics.density).toInt()))
        rootLayout.addView(webView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootLayout)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (this@ModuleWebUiActivity::webView.isInitialized && webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        configureWebView()
        prepareSession()
    }

    @SuppressLint("JavascriptInterface")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
        }
        webView.addJavascriptInterface(KsuJsBridge(), "ksu")
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (!sessionReady) return null
                val url = request.url ?: return null
                if (!isInternalUri(url)) return null
                return serveModuleFile(url.path.orEmpty())
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url ?: return false
                if (isInternalUri(uri)) {
                    return false
                }
                view.removeJavascriptInterface("ksu")
                openExternal(uri)
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                if (url != null && isInternalUri(Uri.parse(url))) {
                    mainHandler.post { statusView.visibility = android.view.View.GONE }
                    view?.evaluateJavascript(BRIDGE_COMPAT_JS, null)
                } else if (url != null && url.startsWith("about:")) {
                    view?.evaluateJavascript(BRIDGE_COMPAT_JS, null)
                }
                super.onPageStarted(view, url, favicon)
            }
        }
    }

    private fun prepareSession() {
        statusView.visibility = android.view.View.VISIBLE
        Thread {
            val key = superKey
            if (key.isNullOrBlank()) {
                mainHandler.post { showError("管理器自动认证不可用，无法读取模块 WebUI 目录") }
                return@Thread
            }
            val root = "/data/adb/modules/$moduleId/webroot"
            val destDir = File(cacheDir, "webui-root-${System.nanoTime()}")
            destDir.mkdirs()
            val shCopy = "mkdir -p \"$2\" && cp -R \"$1\"/. \"$2\"/ && chmod -R u+rwX,go+rX \"$2\""
            val copyRes = ApdClient.rootExec(
                this,
                key,
                command = listOf("/system/bin/sh", "-c", shCopy, "sproot-webui", root, destDir.absolutePath),
                timeoutSec = 30,
            )
            val idx = File(destDir, "index.html")
            if (!copyRes.ok || !idx.isFile) {
                destDir.deleteRecursively()
                mainHandler.post { showError("模块 $moduleId 下未找到 webroot/index.html，或当前无 root 权限读取") }
                return@Thread
            }
            val previous = sessionDir
            sessionDir = destDir
            previous?.let { Thread { runCatching { it.deleteRecursively() } }.start() }
            sessionReady = true
            mainHandler.post {
                webView.loadUrl("https://$WEB_HOST/")
            }
        }.start()
    }

    private fun showError(message: String) {
        AppLog.error("WebUI", message)
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        statusView.text = message + "\n\n点击此处重试"
        statusView.setOnClickListener { prepareSession() }
    }

    private fun isInternalUri(uri: Uri): Boolean {
        return uri.scheme == "https" && uri.host.equals(WEB_HOST, ignoreCase = true)
    }

    private fun openExternal(uri: Uri) {
        if (uri.scheme != "http" && uri.scheme != "https") return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "没有可打开该链接的应用", Toast.LENGTH_SHORT).show()
        }
    }

    private fun serveModuleFile(rawPath: String): WebResourceResponse? {
        val rootDir = sessionDir ?: return errorResponse(503, "session not ready")
        val rawDecoded = Uri.decode(rawPath)
        if (rawDecoded.contains("..") || rawPath.contains("..")) {
            return errorResponse(400, "bad path")
        }
        val decoded = rawDecoded.trimStart('/')
        val rel = if (decoded.isEmpty() || decoded.endsWith('/')) decoded + "index.html" else decoded
        if (rel.contains('\u0000') || rel.contains('\\') || rel.startsWith('/')) {
            return errorResponse(400, "bad path")
        }
        val rootCanonical = runCatching { rootDir.canonicalFile }.getOrNull()
            ?: return errorResponse(500, "cache dir error")
        val target = runCatching { File(rootCanonical, rel).canonicalFile }.getOrNull()
            ?: return errorResponse(400, "bad path")
        if (target.path != rootCanonical.path && !target.path.startsWith(rootCanonical.path + File.separator)) {
            return errorResponse(403, "forbidden")
        }
        return try {
            if (!target.isFile) return errorResponse(404, "not found")
            val bytes = target.readBytes()
            val ext = rel.substringAfterLast('.', "").lowercase()
            val mime = mimeFor(ext)
            val encoding = if (mime.startsWith("text/") || mime in TEXT_LIKE_MIMES) "utf-8" else null
            WebResourceResponse(
                mime,
                encoding,
                200,
                "OK",
                mapOf(
                    "Access-Control-Allow-Origin" to "*",
                    "Cache-Control" to "no-store",
                    "X-Content-Type-Options" to "nosniff",
                ),
                ByteArrayInputStream(bytes),
            )
        } catch (t: Throwable) {
            AppLog.warn("WebUI", "读取缓存资源失败 ($rel): ${t.message}")
            errorResponse(500, t.message ?: "io error")
        }
    }

    private fun mimeFor(ext: String): String = when (ext) {
        "html", "htm" -> "text/html"
        "js", "mjs" -> "application/javascript"
        "css" -> "text/css"
        "json", "map" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "ico" -> "image/x-icon"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "wasm" -> "application/wasm"
        "txt", "log", "conf", "cfg", "ini" -> "text/plain"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    private fun errorResponse(code: Int, msg: String): WebResourceResponse {
        val reason = when (code) {
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            else -> "Error"
        }
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            code,
            reason,
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(msg.toByteArray(Charsets.UTF_8)),
        )
    }

    private fun evalJs(script: String) {
        mainHandler.post {
            if (this@ModuleWebUiActivity::webView.isInitialized) {
                webView.evaluateJavascript(script, null)
            }
        }
    }

    inner class KsuJsBridge {
        private fun runShell(cmd: String, optionsJson: String?): Triple<Int, String, String> {
            val key = superKey
            if (key.isNullOrBlank()) return Triple(1, "", "manager root key unavailable")
            val fullCmd = buildString {
                if (!optionsJson.isNullOrBlank() && optionsJson.trim() != "null") {
                    runCatching {
                        val opts = JSONObject(optionsJson)
                        val cwd = opts.optString("cwd")
                        if (cwd.isNotBlank()) append("cd ").append(shellQuote(cwd)).append(" && ")
                        val env = opts.optJSONObject("env")
                        if (env != null) {
                            val keys = env.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                if (k.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$"))) {
                                    append("export ").append(k).append('=').append(shellQuote(env.optString(k))).append("; ")
                                }
                            }
                        }
                    }
                }
                append(cmd)
            }
            val r = ApdClient.rootExec(
                this@ModuleWebUiActivity,
                key,
                command = listOf("/system/bin/sh", "-c", fullCmd),
                timeoutSec = 60,
                outputLineLimit = 8000,
            )
            return Triple(r.exitCode, r.stdout.trimEnd('\n'), r.stderr)
        }

        private fun shellQuote(v: String): String = "'" + v.replace("'", "'\\''") + "'"

        @JavascriptInterface
        fun exec(cmd: String): String {
            val (_, stdout, stderr) = runShell(cmd, null)
            return stdout.ifBlank { stderr }
        }

        @JavascriptInterface
        fun exec(cmd: String, callbackFunc: String) {
            exec(cmd, null, callbackFunc)
        }

        @JavascriptInterface
        fun exec(cmd: String, options: String?, callbackFunc: String) {
            Thread {
                val (code, stdout, stderr) = runShell(cmd, options)
                if (CALLBACK_NAME_REGEX.matches(callbackFunc)) {
                    evalJs(
                        "(function(){try{$callbackFunc($code,${JSONObject.quote(stdout)},${JSONObject.quote(stderr)})}catch(e){console.error(e)}})()"
                    )
                }
            }.start()
        }

        private fun emitChildStream(cbName: String, stream: String, text: String) {
            if (!CALLBACK_NAME_REGEX.matches(cbName)) return
            val js = "(function(){try{var c=window[$cbName];if(c&&c.$stream&&c.$stream.emit){c.$stream.emit('data',${JSONObject.quote(text)});}}catch(e){}})()"
            evalJs(js)
        }

        private fun emitChildExit(cbName: String, code: Int) {
            if (!CALLBACK_NAME_REGEX.matches(cbName)) return
            evalJs("(function(){try{var c=window[$cbName];if(c&&c.emit){c.emit('exit',$code);}}catch(e){}})()")
        }

        private fun emitChildError(cbName: String, message: String, code: Int) {
            if (!CALLBACK_NAME_REGEX.matches(cbName)) return
            val q = JSONObject.quote(message)
            evalJs("(function(){try{var c=window[$cbName];if(c&&c.emit){var e=new Error($q);e.exitCode=$code;c.emit('error',e);}}catch(e){}})()")
        }

        @JavascriptInterface
        fun spawn(command: String, argsJson: String?, options: String?, callbackObjName: String) {
            Thread {
                if (!CALLBACK_NAME_REGEX.matches(callbackObjName)) return@Thread
                val key = superKey
                if (key.isNullOrBlank()) {
                    emitChildStream(callbackObjName, "stderr", "manager root key unavailable\n")
                    emitChildError(callbackObjName, "manager root key unavailable", 1)
                    emitChildExit(callbackObjName, 1)
                    return@Thread
                }
                val cmdWithArgs = buildString {
                    append(command)
                    if (!argsJson.isNullOrBlank() && argsJson.trim() != "null") {
                        runCatching {
                            val arr = org.json.JSONArray(argsJson)
                            for (i in 0 until arr.length()) {
                                append(' ').append(shellQuote(arr.getString(i)))
                            }
                        }.onFailure { emitChildError(callbackObjName, "invalid args json", 2) }
                    }
                }
                var script = cmdWithArgs
                if (!options.isNullOrBlank() && options.trim() != "null") {
                    runCatching {
                        val opts = JSONObject(options)
                        val prefix = StringBuilder()
                        val cwd = opts.optString("cwd")
                        if (cwd.isNotBlank()) prefix.append("cd ").append(shellQuote(cwd)).append("; ")
                        val env = opts.optJSONObject("env")
                        if (env != null) {
                            val keys = env.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                if (k.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$"))) {
                                    prefix.append("export ").append(k).append('=').append(shellQuote(env.optString(k))).append("; ")
                                }
                            }
                        }
                        script = prefix.toString() + script
                    }
                }
                val r = runCatching {
                    ApdClient.rootExec(
                        this@ModuleWebUiActivity,
                        key,
                        command = listOf("/system/bin/sh", "-c", script),
                        timeoutSec = 300,
                        outputLineLimit = 5000,
                    )
                }.getOrNull()
                if (r == null) {
                    emitChildError(callbackObjName, "process exec failed", 1)
                    emitChildExit(callbackObjName, 1)
                } else {
                    if (r.stdout.isNotBlank()) emitChildStream(callbackObjName, "stdout", r.stdout.trimEnd('\n') + "\n")
                    if (r.stderr.isNotBlank()) emitChildStream(callbackObjName, "stderr", r.stderr)
                    if (r.exitCode != 0) emitChildError(callbackObjName, r.stderr.ifBlank { "exit code ${r.exitCode}" }, r.exitCode)
                    emitChildExit(callbackObjName, r.exitCode)
                }
            }.start()
        }

        @JavascriptInterface
        fun toast(msg: String) {
            mainHandler.post {
                Toast.makeText(this@ModuleWebUiActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun exit() {
            mainHandler.post { finish() }
        }

        @JavascriptInterface
        fun fullScreen(enable: Boolean) {
            mainHandler.post {
                val flags = android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                    android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                window.decorView.systemUiVisibility = if (enable) flags else 0
            }
        }

        @JavascriptInterface
        fun moduleInfo(): String {
            return JSONObject().apply {
                put("id", moduleId)
                put("moduleDir", "/data/adb/modules/$moduleId")
                put("webDir", "/data/adb/modules/$moduleId/webroot")
            }.toString()
        }
    }

    private var sessionDir: File? = null

    override fun onDestroy() {
        sessionReady = false
        if (this::webView.isInitialized) {
            runCatching { webView.removeJavascriptInterface("ksu") }
            runCatching { webView.stopLoading() }
            runCatching { webView.destroy() }
        }
        sessionDir?.let { dir -> Thread { runCatching { dir.deleteRecursively() } }.start() }
        sessionDir = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_MODULE_ID = "module_id"
        private const val EXTRA_MODULE_NAME = "module_name"
        private const val WEB_HOST = "sproot-webui.local"
        private val MODULE_ID_REGEX = Regex("^[A-Za-z][A-Za-z0-9._-]*$")
        private val CALLBACK_NAME_REGEX = Regex("^[A-Za-z_$][A-Za-z0-9_$.]*$")
        private val TEXT_LIKE_MIMES = setOf("application/javascript", "application/json", "image/svg+xml")

        private val BRIDGE_COMPAT_JS = """""
            // KernelSU and APatch both expose window.ksu; nothing extra required.
        """.trimIndent()

        fun intent(context: Context, moduleId: String, moduleName: String): Intent {
            return Intent(context, ModuleWebUiActivity::class.java)
                .putExtra(EXTRA_MODULE_ID, moduleId)
                .putExtra(EXTRA_MODULE_NAME, moduleName)
        }
    }
}
