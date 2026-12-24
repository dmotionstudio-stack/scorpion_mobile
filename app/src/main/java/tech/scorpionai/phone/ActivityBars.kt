package tech.scorpionai.phone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Shows what Scorpion is doing, with a word under it: bars that follow your voice while it listens and its own voice while it speaks (the sound of
 * this moment is in the middle and runs outwards), and three dots that pulse in turn while it thinks. It fades in and out, and draws nothing while
 * idle. When animations are switched off in the phone's settings, the bars still follow the sound and nothing else moves.
 */
class ActivityBars(context: Context) : View(context) {
    var state: OrbState = OrbState.IDLE
        set(value) {
            if (field == value) return
            field = value
            level = 0f
            if (value != OrbState.IDLE) {
                shown = value
                visibility = VISIBLE
                contentDescription = word(value)
            }
            invalidate()
        }

    /** How loud it is now, from 0 to 1. */
    var level: Float = 0f

    var color: Int = 0xFFFFFFFF.toInt()
        set(value) {
            field = value
            invalidate()
        }

    private var shown = OrbState.IDLE // what is drawn: stays the last thing while it fades out
    private var fade = 0f
    private var smooth = 0f
    private val wave = FloatArray(SIDE + 1) // the level now, a moment ago, before that ...
    private var stepped = 0f
    private var last = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Fonts.mono
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.12f
        textSize = 11f * resources.configuration.fontScale * resources.displayMetrics.density
    }
    private val rect = RectF()

    init {
        visibility = GONE
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private fun word(s: OrbState) = when (s) {
        OrbState.LISTENING -> "Listening"
        OrbState.THINKING -> "Thinking"
        OrbState.SPEAKING -> "Speaking"
        OrbState.IDLE -> ""
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
        last = now
        val moving = ValueAnimator.areAnimatorsEnabled()
        val on = state != OrbState.IDLE
        fade = if (!moving) (if (on) 1f else 0f) else (fade + (if (on) dt else -dt) / 0.2f).coerceIn(0f, 1f)
        if (!on && fade == 0f) {
            last = 0L
            smooth = 0f
            wave.fill(0f)
            post { if (state == OrbState.IDLE) visibility = GONE }
            return
        }
        // Up at once with the sound, down more slowly: the way a level meter moves.
        smooth += (level - smooth) * (1f - exp(-dt * if (level > smooth) 30f else 9f))
        stepped += dt
        while (stepped >= STEP) {
            stepped -= STEP
            for (i in SIDE downTo 1) wave[i] = wave[i - 1]
        }
        wave[0] = smooth

        val t = if (moving) now / 1e9 else 0.0
        val room = height - label.textSize * 1.7f
        val mid = room / 2f
        val cx = width / 2f
        paint.color = color
        if (shown == OrbState.THINKING) {
            // Three dots, each swelling a third of a beat after the one before.
            for (i in 0 until 3) {
                val phase = ((sin(t * 5.0 - i * 1.1) + 1.0) / 2.0).toFloat()
                paint.alpha = ((90 + 165 * phase) * fade).toInt()
                canvas.drawCircle(cx + (i - 1) * room * 0.5f, mid, room * (0.09f + 0.06f * phase), paint)
            }
        } else {
            val gap = width / (SIDE * 2 + 1f)
            val bar = gap * 0.46f
            for (i in -SIDE..SIDE) {
                val far = abs(i)
                val breath = 0.03f * (1f + sin(t * 2.4 - far * 0.6).toFloat()) // alive in the silence too, but clearly not a voice
                val h = (room * (0.10f + breath + 0.85f * wave[far] * (1f - 0.08f * far))).coerceIn(bar, room)
                paint.alpha = ((255 - 22 * far) * fade).toInt()
                val x = cx + i * gap
                rect.set(x - bar / 2f, mid - h / 2f, x + bar / 2f, mid + h / 2f)
                canvas.drawRoundRect(rect, bar / 2f, bar / 2f, paint)
            }
        }
        label.color = 0xFFFFFFFF.toInt()
        label.alpha = (190 * fade).toInt()
        canvas.drawText(word(shown), cx, height - label.textSize * 0.35f, label)
        postInvalidateOnAnimation()
    }

    private companion object {
        const val SIDE = 6 // bars on each side of the middle one
        const val STEP = 0.045f // seconds for the sound to move one bar outwards
    }
}
