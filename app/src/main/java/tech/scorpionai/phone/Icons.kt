package tech.scorpionai.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/** A small rounded square with a white symbol on a colour: the icons of the menu (drawn here, so the app needs no image files). */
class IconBadge(context: Context, private val name: String) : View(context) {
    private val base = COLOURS[name] ?: 0xFF64748B.toInt()
    private val back = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0xFFFFFFFF.toInt()
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFFFFF.toInt()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        // The colour, a little lighter at the top, like a glossy button.
        back.shader = LinearGradient(0f, 0f, 0f, h, lighter(base), base, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(0f, 0f, w, h), w * 0.26f, w * 0.26f, back)
        canvas.save()
        canvas.translate(w * 0.17f, h * 0.17f)
        canvas.scale(w * 0.66f / 24f, h * 0.66f / 24f)
        glyph(canvas)
        canvas.restore()
    }

    private fun lighter(c: Int): Int {
        val r = ((c shr 16) and 255) + 45
        val g = ((c shr 8) and 255) + 45
        val b = (c and 255) + 45
        return (0xFF shl 24) or (r.coerceAtMost(255) shl 16) or (g.coerceAtMost(255) shl 8) or b.coerceAtMost(255)
    }

    private fun glyph(c: Canvas) {
        when (name) {
            "model" -> {
                c.drawRoundRect(RectF(7f, 7f, 17f, 17f), 2f, 2f, line)
                for (v in listOf(10f, 14f)) {
                    c.drawLine(v, 4f, v, 7f, line)
                    c.drawLine(v, 17f, v, 20f, line)
                    c.drawLine(4f, v, 7f, v, line)
                    c.drawLine(17f, v, 20f, v, line)
                }
            }
            "palette" -> {
                c.drawCircle(12f, 12f, 8f, line)
                c.drawCircle(9f, 10f, 1.4f, fill)
                c.drawCircle(13.5f, 8.5f, 1.4f, fill)
                c.drawCircle(16f, 12.5f, 1.4f, fill)
            }
            "orb" -> {
                c.drawCircle(12f, 12f, 4.6f, fill)
                c.drawOval(RectF(3f, 8.5f, 21f, 15.5f), line)
            }
            "face" -> {
                c.drawCircle(12f, 12f, 8f, line)
                c.drawCircle(9f, 10.2f, 1.2f, fill)
                c.drawCircle(15f, 10.2f, 1.2f, fill)
                c.drawArc(RectF(8f, 9f, 16f, 17f), 25f, 130f, false, line)
            }
            "mic" -> {
                c.drawRoundRect(RectF(9f, 3f, 15f, 14f), 3f, 3f, line)
                c.drawArc(RectF(6f, 8f, 18f, 19f), 0f, 180f, false, line)
                c.drawLine(12f, 19f, 12f, 22f, line)
            }
            "wave" -> {
                c.drawLine(5f, 10f, 5f, 14f, line)
                c.drawLine(9f, 6f, 9f, 18f, line)
                c.drawLine(13f, 3f, 13f, 21f, line)
                c.drawLine(17f, 8f, 17f, 16f, line)
                c.drawLine(21f, 10.5f, 21f, 13.5f, line)
            }
            "speaker" -> {
                val p = Path()
                p.moveTo(4f, 10f)
                p.lineTo(8f, 10f)
                p.lineTo(13f, 6f)
                p.lineTo(13f, 18f)
                p.lineTo(8f, 14f)
                p.lineTo(4f, 14f)
                p.close()
                c.drawPath(p, fill)
                c.drawArc(RectF(10f, 8f, 18f, 16f), -50f, 100f, false, line)
                c.drawArc(RectF(8f, 5f, 21f, 19f), -50f, 100f, false, line)
            }
            "chat" -> {
                c.drawRoundRect(RectF(4f, 5f, 20f, 16f), 3f, 3f, line)
                val p = Path()
                p.moveTo(9f, 16f)
                p.lineTo(8f, 20f)
                p.lineTo(13f, 16f)
                c.drawPath(p, line)
            }
            "trash" -> {
                c.drawLine(5f, 7f, 19f, 7f, line)
                c.drawRoundRect(RectF(7f, 9f, 17f, 20f), 2f, 2f, line)
                c.drawLine(10f, 7f, 10f, 4f, line)
                c.drawLine(14f, 7f, 14f, 4f, line)
                c.drawLine(10f, 4f, 14f, 4f, line)
            }
            "info" -> {
                c.drawCircle(12f, 12f, 8f, line)
                c.drawLine(12f, 11f, 12f, 16f, line)
                c.drawCircle(12f, 8f, 1.2f, fill)
            }
            "sliders" -> {
                c.drawLine(5f, 8f, 19f, 8f, line)
                c.drawLine(5f, 16f, 19f, 16f, line)
                c.drawCircle(9f, 8f, 2.3f, fill)
                c.drawCircle(15f, 16f, 2.3f, fill)
            }
            "speed" -> {
                c.drawArc(RectF(4f, 6f, 20f, 22f), 180f, 180f, false, line)
                c.drawLine(12f, 14f, 16f, 9f, line)
            }
            "download" -> {
                c.drawLine(12f, 4f, 12f, 15f, line)
                c.drawLine(7f, 11f, 12f, 16f, line)
                c.drawLine(17f, 11f, 12f, 16f, line)
                c.drawLine(5f, 20f, 19f, 20f, line)
            }
            "screen" -> {
                c.drawRoundRect(RectF(4f, 5f, 20f, 17f), 2f, 2f, line)
                c.drawLine(9f, 21f, 15f, 21f, line)
                c.drawLine(12f, 17f, 12f, 21f, line)
            }
            "hello" -> {
                c.drawCircle(12f, 12f, 8f, line)
                c.drawLine(8f, 12f, 16f, 12f, line)
                c.drawLine(12f, 8f, 12f, 16f, line)
            }
            else -> c.drawCircle(12f, 12f, 6f, line)
        }
    }

    companion object {
        private val COLOURS = mapOf(
            "model" to 0xFF3B82F6.toInt(),
            "palette" to 0xFFEC4899.toInt(),
            "orb" to 0xFF8B5CF6.toInt(),
            "face" to 0xFFF59E0B.toInt(),
            "mic" to 0xFF10B981.toInt(),
            "wave" to 0xFF22C55E.toInt(),
            "speaker" to 0xFF14B8A6.toInt(),
            "chat" to 0xFF0EA5E9.toInt(),
            "trash" to 0xFFEF4444.toInt(),
            "info" to 0xFF64748B.toInt(),
            "sliders" to 0xFF6366F1.toInt(),
            "speed" to 0xFFF97316.toInt(),
            "download" to 0xFF2563EB.toInt(),
            "screen" to 0xFFA855F7.toInt(),
            "hello" to 0xFF06B6D4.toInt(),
        )
    }
}
