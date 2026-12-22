package tech.scorpionai.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * A small animation that shows what Scorpion is doing: bars that rise and fall like a sound while it listens (slow) or speaks (quick), and
 * three dots that pulse in turn while it thinks and writes the answer. Nothing is drawn while it is idle.
 */
class ActivityBars(context: Context) : View(context) {
    var state: OrbState = OrbState.IDLE
        set(value) {
            if (field == value) return
            field = value
            visibility = if (value == OrbState.IDLE) GONE else VISIBLE
            invalidate()
        }

    var color: Int = 0xFFFFFFFF.toInt()
        set(value) {
            field = value
            paint.color = value
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@ActivityBars.color }
    private val rect = RectF()

    init {
        visibility = GONE
    }

    override fun onDraw(canvas: Canvas) {
        if (state == OrbState.IDLE) return
        val t = System.nanoTime() / 1_000_000_000.0
        val w = width.toFloat()
        val h = height.toFloat()
        val mid = h / 2f
        if (state == OrbState.THINKING) {
            // Three dots, each swelling a third of a beat after the one before.
            val r = h * 0.14f
            for (i in 0 until 3) {
                val phase = (sin(t * 5.0 - i * 1.1) + 1.0) / 2.0
                paint.alpha = (90 + 165 * phase).toInt()
                canvas.drawCircle(w / 2f + (i - 1) * h * 0.55f, mid, (r * (0.7 + 0.6 * phase)).toFloat(), paint)
            }
        } else {
            val speed = if (state == OrbState.SPEAKING) 9.0 else 4.0
            val count = 9
            val gap = w / count
            val bar = gap * 0.5f
            for (i in 0 until count) {
                // Each bar moves on its own rhythm, so it looks like a voice and not a metronome.
                val a = abs(sin(t * speed + i * 0.9)) * 0.6 + abs(sin(t * speed * 0.53 + i * 1.7)) * 0.4
                val bh = (h * (0.18 + 0.78 * a)).toFloat()
                val x = gap * i + (gap - bar) / 2f
                paint.alpha = 230
                rect.set(x, mid - bh / 2f, x + bar, mid + bh / 2f)
                canvas.drawRoundRect(rect, bar / 2f, bar / 2f, paint)
            }
        }
        postInvalidateOnAnimation()
    }
}
