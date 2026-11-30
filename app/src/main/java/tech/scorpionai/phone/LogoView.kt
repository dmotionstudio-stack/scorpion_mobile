package tech.scorpionai.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * The Scorpion mark, drawn the way the Windows and Mac app draws it (a blade, a wrapped handle and a ring, turned 45 degrees to the
 * left), in the colours of the theme.
 */
class LogoView(context: Context, private var p: Palette) : View(context) {
    /** Draws the mark in the colours of another theme. */
    fun setPalette(next: Palette) {
        p = next
        invalidate()
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.4f
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.scale(width / 100f, height / 100f)
        // The same transforms as the drawing on the desktop: turn by -45 degrees about (50, 53), and make the mark 18% larger.
        canvas.rotate(-45f, 50f, 53f)
        canvas.translate(50f, 53f)
        canvas.scale(1.18f, 1.18f)
        canvas.translate(-50f, -53f)

        // The blade, and the shadow on its left half.
        val blade = Path()
        blade.moveTo(43.7f, 47f)
        blade.lineTo(38.5f, 36.6f)
        blade.lineTo(50f, 10f)
        blade.lineTo(61.5f, 36.6f)
        blade.lineTo(56.3f, 47f)
        blade.close()
        fill.color = p.accent
        canvas.drawPath(blade, fill)
        val shade = Path()
        shade.moveTo(43.7f, 47f)
        shade.lineTo(38.5f, 36.6f)
        shade.lineTo(50f, 10f)
        shade.lineTo(50f, 47f)
        shade.close()
        fill.color = 0x38000000
        canvas.drawPath(shade, fill)

        // The handle and the four wraps on it.
        fill.color = p.accent2
        canvas.drawRect(46.4f, 46f, 53.6f, 80f, fill)
        fill.color = p.logoWrap
        for (y in floatArrayOf(52f, 59f, 66f, 73f)) canvas.drawRect(46.4f, y, 53.6f, y + 3f, fill)

        // The ring at the end.
        ring.color = p.accent
        canvas.drawCircle(50f, 86.5f, 5.9f, ring)
        canvas.restore()
    }
}
