package tech.scorpionai.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONObject
import java.io.ByteArrayInputStream

enum class OrbState(val js: String) { IDLE("standby"), LISTENING("listening"), THINKING("thinking"), SPEAKING("speaking") }

/**
 * The orb and the humanoid of Scorpion for desktop (the same orb.js and humanoid.js, in assets/orb), drawn in a web view. The page is
 * served from the app's own files, and every other address is blocked: the orb never uses the network.
 */
@SuppressLint("SetJavaScriptEnabled")
class OrbWeb(context: Context, private val onTap: () -> Unit) : FrameLayout(context) {
    private val web = WebView(context)
    private var ready = false

    /** What the page reported about the graphics, and its messages and errors (newest last): shown in the app's diagnostics. */
    var info: String = "not started"
        private set
    val log = ArrayList<String>()

    /** Called (on the main thread) when the page reports a problem drawing. */
    var onProblem: (String) -> Unit = {}

    var state: OrbState = OrbState.IDLE
        set(value) {
            if (field != value) {
                field = value
                push()
            }
        }

    /** How loud it is (0 to 1): the voice level while listening, the beat while speaking. */
    var level: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            push()
        }

    /** "classic" (the 3D orb) or "humanoid". A change starts the page afresh, so the new picture gets a clean graphics context. */
    var look: String = "classic"
        set(value) {
            if (field == value) return
            field = value
            if (ready) {
                ready = false
                web.loadUrl(URL)
            } else {
                push()
            }
        }

    var accent: String = "#6C8CFF"
        set(value) {
            field = value
            push()
        }

    init {
        web.setBackgroundColor(Color.TRANSPARENT)
        web.settings.javaScriptEnabled = true
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.addJavascriptInterface(Bridge(), "Android")
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                if (message != null) note("${message.messageLevel()}: ${message.message()}")
                return true
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url ?: return null
                if (url.host != HOST) {
                    note("blocked: ${url.host}")
                    return reply(403, "Blocked")
                }
                val path = url.path.orEmpty().trimStart('/').ifEmpty { "orb.html" }
                return try {
                    WebResourceResponse(mimeOf(path), "utf-8", context.assets.open("orb/$path"))
                } catch (_: Exception) {
                    note("missing file: $path")
                    reply(404, "Not found")
                }
            }
        }
        // A screen reader gets one button here, not the inside of a web page.
        web.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        contentDescription = "Talk to Scorpion"
        setOnClickListener { onTap() }
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        web.loadUrl(URL)
    }

    private fun reply(code: Int, text: String) =
        WebResourceResponse("text/plain", "utf-8", code, text, emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun mimeOf(path: String) = when {
        path.endsWith(".js") -> "text/javascript"
        path.endsWith(".html") -> "text/html"
        path.endsWith(".css") -> "text/css"
        else -> "application/octet-stream"
    }

    private fun note(line: String) {
        post {
            log.add(line.take(300))
            while (log.size > 40) log.removeAt(0)
        }
    }

    private fun push() {
        if (!ready) return
        val message = JSONObject()
            .put("state", state.js)
            .put("level", level.toDouble())
            .put("accent", accent)
            .put("look", look)
            .put("lines", "subtle")
            .put("style", "hologram")
            .put("glow", "normal")
        web.evaluateJavascript("window.setOrb && window.setOrb($message)", null)
    }

    private var lastGaze = 0L

    /** Where the orb looks, from -1 to 1 on each side: it turns its head towards the face the camera sees (about fifteen times a second at most). */
    fun gaze(x: Float, y: Float) {
        if (!ready) return
        val now = System.currentTimeMillis()
        if (now - lastGaze < 66) return
        lastGaze = now
        web.evaluateJavascript("window.setGaze && window.setGaze($x, $y)", null)
    }

    /** A reaction of the orb or the humanoid: "wave" (hello), "nod" (yes, good) or "shake". */
    fun react(kind: String) {
        if (ready) web.evaluateJavascript("window.react && window.react('$kind')", null)
    }

    fun pause() = web.onPause()

    fun resume() = web.onResume()

    fun destroy() {
        removeView(web)
        web.destroy()
    }

    private inner class Bridge {
        @JavascriptInterface
        fun ready() {
            post {
                ready = true
                push()
            }
        }

        @JavascriptInterface
        fun tap() {
            post { onTap() }
        }

        @JavascriptInterface
        fun info(message: String) {
            post { info = message }
        }

        @JavascriptInterface
        fun problem(message: String) {
            note("problem: $message")
            post { onProblem(message) }
        }
    }

    companion object {
        private const val HOST = "scorpion.local"
        private const val URL = "https://scorpion.local/orb.html"
    }
}
