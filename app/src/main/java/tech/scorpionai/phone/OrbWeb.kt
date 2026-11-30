package tech.scorpionai.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.JavascriptInterface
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
            field = value
            push()
        }

    /** "classic" (the 3D orb) or "humanoid". */
    var look: String = "classic"
        set(value) {
            field = value
            push()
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
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url ?: return null
                if (url.host != HOST) return reply(403, "Blocked")
                val path = url.path.orEmpty().trimStart('/').ifEmpty { "orb.html" }
                return try {
                    WebResourceResponse(mimeOf(path), "utf-8", context.assets.open("orb/$path"))
                } catch (_: Exception) {
                    reply(404, "Not found")
                }
            }
        }
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        web.loadUrl("https://$HOST/orb.html")
    }

    private fun reply(code: Int, text: String) =
        WebResourceResponse("text/plain", "utf-8", code, text, emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun mimeOf(path: String) = when {
        path.endsWith(".js") -> "text/javascript"
        path.endsWith(".html") -> "text/html"
        path.endsWith(".css") -> "text/css"
        else -> "application/octet-stream"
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
        fun problem(message: String) {
            // The picture just stays as it is; the app works without it.
        }
    }

    companion object {
        private const val HOST = "scorpion.local"
    }
}
