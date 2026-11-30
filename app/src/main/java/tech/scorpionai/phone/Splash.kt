package tech.scorpionai.phone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.Gravity
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.sin

/** A glowing ball that swells in, then breathes. */
private class GlowView(context: Context, private val accent: Int) : android.view.View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var grow = 0f // 0 to 1: the ball swelling in
    var t = 0f // time, for the breathing

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val base = minOf(width, height) / 2f
        val breathe = 1f + 0.05f * sin(t * 2f * Math.PI.toFloat())
        val r = base * 0.45f * grow * breathe
        if (r <= 1f) return
        val halo = r * 2.4f
        val clear = accent and 0x00FFFFFF
        paint.shader = RadialGradient(cx, cy, halo, intArrayOf((accent and 0x00FFFFFF) or 0x66000000, clear), floatArrayOf(0.25f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, halo, paint)
        paint.shader = RadialGradient(cx - r * 0.25f, cy - r * 0.3f, r * 1.3f, intArrayOf(0xFFFFFFFF.toInt(), accent), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, paint)
    }
}

/** The welcome when the app opens: the ball swells in, the name appears, then it all fades away. A tap skips it. */
class Splash(context: Context, private val p: Palette, private val whenDone: () -> Unit) : FrameLayout(context) {
    private val glow = GlowView(context, p.accent)
    private val title = TextView(context)
    private val tagline = TextView(context)
    private var finished = false
    private val breathing = ValueAnimator.ofFloat(0f, 1f)

    init {
        setBackgroundColor(p.bg)
        isClickable = true
        setOnClickListener { finish() }

        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER
        val size = (context.resources.displayMetrics.density * 220).toInt()
        column.addView(glow, LinearLayout.LayoutParams(size, size))

        title.text = "SCORPION"
        title.textSize = 30f
        title.letterSpacing = 0.9f
        title.setTextColor(p.text)
        title.alpha = 0f
        column.addView(title)

        tagline.text = "Private AI that lives on your phone"
        tagline.textSize = 14f
        tagline.setTextColor(p.sub)
        tagline.alpha = 0f
        tagline.setPadding(0, (context.resources.displayMetrics.density * 8).toInt(), 0, 0)
        column.addView(tagline)

        addView(column, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun play() {
        breathing.duration = 2400
        breathing.repeatCount = ValueAnimator.INFINITE
        breathing.interpolator = LinearInterpolator()
        breathing.addUpdateListener {
            glow.t = it.animatedValue as Float
            glow.invalidate()
        }
        breathing.start()

        // The ball swells in.
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener {
                glow.grow = it.animatedValue as Float
                glow.invalidate()
            }
            start()
        }
        // The name comes in, its letters drawing together.
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            startDelay = 500
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                val v = it.animatedValue as Float
                title.alpha = v
                title.letterSpacing = 0.9f - 0.65f * v
            }
            start()
        }
        tagline.animate().alpha(1f).setStartDelay(1100).setDuration(600).start()
        postDelayed({ finish() }, 2400)
    }

    private fun finish() {
        if (finished) return
        finished = true
        isClickable = false
        animate().alpha(0f).setStartDelay(0).setDuration(450).withEndAction {
            breathing.cancel()
            (parent as? ViewGroup)?.removeView(this)
            whenDone()
        }.start()
    }
}
