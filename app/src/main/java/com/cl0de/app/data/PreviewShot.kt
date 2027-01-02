package com.cl0de.app.data

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.cl0de.app.Graph
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A screenshot of a preview page for the agent (the phone MCP tool `preview_shot`): the page is opened
 * in an off-screen WebView like the widget pages, waited for, photographed, and saved under
 * /root/outbox/previews. The tool returns the path as text plus the title, the final URL, console
 * errors and a piece of the page text; the agent reads the picture with its read tool.
 * Only the agent's own pages: a dev server on localhost, or an .html file in the environment.
 * A free internet URL is refused, so this never becomes a general browser with the app's storage.
 */
object PreviewShot {
    private val turn = Mutex()

    private fun resolve(target: String): String {
        val t = target.trim()
        if (t.startsWith("http://") || t.startsWith("https://")) {
            val uri = android.net.Uri.parse(t)
            require(uri.host in setOf("127.0.0.1", "localhost", "0.0.0.0")) {
                "preview_shot only photographs a local dev server (localhost) or an .html file in the environment, not internet pages."
            }
            return t.replace("://localhost", "://127.0.0.1").replace("://0.0.0.0", "://127.0.0.1")
        }
        require(t.startsWith("/")) { "Give a localhost dev server URL or the absolute path of an .html file." }
        val segs = t.split('/').filter { it.isNotEmpty() }
        require(segs.firstOrNull() in setOf("root", "tmp") && segs.none { it.startsWith(".") }) {
            "Only files under /root or /tmp can be photographed, and never hidden folders."
        }
        require(t.endsWith(".html", true) || t.endsWith(".htm", true)) { "Only an .html file can be photographed." }
        require(Graph.paths.host(t).isFile) { "No such file: $t" }
        return PhoneBridge.previewUrl(t)
    }

    suspend fun shoot(target: String, width: Int?, height: Int?, waitMs: Int?): String = turn.withLock {
        val url = resolve(target)
        val w = (width ?: 412).coerceIn(320, 1080)
        val h = (height ?: 915).coerceIn(480, 1920)
        val wait = (waitMs ?: 800).coerceIn(0, 5_000).toLong()
        withContext(Dispatchers.Main) {
            val errors = mutableListOf<String>()
            val loaded = CompletableDeferred<Unit>()
            var finalUrl = url
            val web = WebView(Graph.app)
            try {
                @SuppressLint("SetJavaScriptEnabled")
                web.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    loadWithOverviewMode = true
                    useWideViewPort = true
                }
                web.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                web.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                        if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR ||
                            m.messageLevel() == ConsoleMessage.MessageLevel.WARNING
                        ) {
                            val line = "${m.messageLevel().name.lowercase()}: ${m.message()} (line ${m.lineNumber()})"
                            if (line !in errors && errors.size < 12) errors += line.take(300)
                        }
                        return true
                    }
                }
                web.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, u: String) {
                        finalUrl = u
                        if (!loaded.isCompleted) loaded.complete(Unit)
                    }
                    override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                        if (req.isForMainFrame) {
                            errors += "page error: ${err.description}"
                            if (!loaded.isCompleted) loaded.complete(Unit)
                        }
                    }
                    override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                        // the page may navigate inside the dev server, never out to the internet
                        val host = req.url.host
                        return host !in setOf("127.0.0.1", "localhost", "0.0.0.0")
                    }
                }
                web.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                web.layout(0, 0, w, h)
                web.loadUrl(url)
                val ok = withTimeoutOrNull(20_000) { loaded.await(); true } ?: false
                if (!ok) errors += "the page did not finish loading in 20 seconds; the picture may be incomplete"
                delay(wait)
                val drawn = CompletableDeferred<Unit>()
                web.postVisualStateCallback(1, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) { drawn.complete(Unit) }
                })
                withTimeoutOrNull(1_500) { drawn.await() }
                val title = web.title.orEmpty()
                val text = pageText(web)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                web.draw(Canvas(bmp))
                val name = "preview-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".jpg"
                val dest = File(Graph.paths.host("/root/outbox/previews"), name).apply { parentFile?.mkdirs() }
                withContext(Dispatchers.IO) {
                    dest.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                }
                buildString {
                    appendLine("Screenshot saved: /root/outbox/previews/$name (${w}x$h)")
                    appendLine("Read that file to see the page.")
                    if (title.isNotBlank()) appendLine("Title: $title")
                    appendLine("URL: $finalUrl")
                    if (errors.isEmpty()) appendLine("Console: no errors")
                    else { appendLine("Console errors:"); errors.forEach { appendLine("- $it") } }
                    if (text.isNotBlank()) { appendLine("Page text:"); append(text.take(2_000)) }
                }.trim()
            } finally {
                web.stopLoading()
                web.destroy()
            }
        }
    }

    private suspend fun pageText(web: WebView): String {
        val d = CompletableDeferred<String>()
        web.evaluateJavascript("(document.body?document.body.innerText:'').replace(/\\s+/g,' ').slice(0,2000)") {
            d.complete(it ?: "\"\"")
        }
        val raw = withTimeoutOrNull(3_000) { d.await() } ?: return ""
        return runCatching {
            (com.cl0de.app.api.OcJson.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        }.getOrDefault("")
    }
}
