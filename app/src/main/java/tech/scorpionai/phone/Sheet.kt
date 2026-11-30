package tech.scorpionai.phone

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Mixes two colours: [t] of [b] in [a]. */
private fun mix(a: Int, b: Int, t: Float): Int {
    fun ch(shift: Int) = (((a shr shift) and 255) * (1 - t) + ((b shr shift) and 255) * t).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/**
 * The rows of a bottom sheet (the app's menu and its pickers): each group is a rounded card with a small heading above it; a row has a
 * coloured icon, a title with a line under it, and a value on the right.
 */
class SheetBuilder(private val activity: Activity, private val p: Palette, private val dialog: Dialog) {
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    /** Where new rows go: the sheet itself, or a region of it that can be refilled (see [region] and [into]). */
    private var target: LinearLayout = column

    /** The card of the group being filled (null before the first section). */
    private var card: LinearLayout? = null

    /** The headings and cards, which slide in one after the other when the sheet opens. */
    val animated = ArrayList<View>()

    private val cardColour = mix(p.panel, p.text, 0.055f)
    private val border = (p.sub and 0x00FFFFFF) or 0x30000000
    private val pressed = (p.accent and 0x00FFFFFF) or 0x28000000

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    private fun holder(): LinearLayout = card ?: target

    /** A part of the sheet whose rows can be replaced later (the list under a row of chips). */
    fun region(): LinearLayout {
        val r = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        target.addView(r)
        return r
    }

    /** Adds the rows made by [block] into [r] instead of at the end of the sheet. */
    fun into(r: LinearLayout, block: SheetBuilder.() -> Unit) {
        val before = target
        val beforeCard = card
        target = r
        card = null
        try {
            block()
        } finally {
            target = before
            card = beforeCard
        }
    }

    /** A small heading that starts a group of rows, which sit together in one rounded card. */
    fun section(text: String) {
        val t = TextView(activity)
        t.text = text.uppercase()
        t.textSize = 12f
        t.letterSpacing = 0.12f
        t.setTypeface(t.typeface, Typeface.BOLD)
        t.setTextColor(p.sub)
        t.setPadding(dp(26), dp(20), dp(20), dp(8))
        target.addView(t)
        val c = LinearLayout(activity)
        c.orientation = LinearLayout.VERTICAL
        val shape = GradientDrawable()
        shape.cornerRadius = dp(18).toFloat()
        shape.setColor(cardColour)
        shape.setStroke(dp(1).coerceAtLeast(1), border)
        c.background = shape
        c.clipToOutline = true
        target.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(14), 0, dp(14), 0) })
        card = c
        animated.add(t)
        animated.add(c)
    }

    /** A line of explanation. */
    fun note(text: String) {
        val t = TextView(activity)
        t.text = text
        t.textSize = 13f
        t.setTextColor(p.sub)
        t.setPadding(dp(20), dp(6), dp(20), dp(8))
        holder().addView(t)
    }

    private fun hairline(into: LinearLayout, startMargin: Int) {
        if (into.childCount == 0) return
        val v = View(activity)
        v.setBackgroundColor(border)
        into.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = startMargin })
    }

    private fun pressFeedback(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.setBackgroundColor(pressed)
                    view.animate().scaleX(0.99f).scaleY(0.99f).setDuration(80).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.background = null
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }
            }
            false
        }
    }

    private fun leading(row: LinearLayout, icon: String?, swatch: Int?) {
        if (icon != null) {
            row.addView(IconBadge(activity, icon), LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(14) })
        } else if (swatch != null) {
            // A round dot of the colour this row picks.
            val dot = View(activity)
            val shape = GradientDrawable()
            shape.shape = GradientDrawable.OVAL
            shape.setColor(swatch)
            shape.setStroke(dp(1), border)
            dot.background = shape
            row.addView(dot, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(14) })
        }
    }

    private fun texts(title: String, subtitle: String?): LinearLayout {
        val col = LinearLayout(activity)
        col.orientation = LinearLayout.VERTICAL
        val t = TextView(activity)
        t.text = title
        t.textSize = 16f
        t.setTypeface(t.typeface, Typeface.BOLD)
        t.setTextColor(p.text)
        col.addView(t)
        if (subtitle != null) {
            val s = TextView(activity)
            s.text = subtitle
            s.textSize = 13f
            s.setTextColor(p.sub)
            s.setPadding(0, dp(2), 0, 0)
            col.addView(s)
        }
        return col
    }

    /** A tappable row: an icon, a title with a smaller line under it, and a value and an arrow on the right. The sheet closes first unless [keepOpen]. */
    fun row(title: String, subtitle: String? = null, value: String? = null, keepOpen: Boolean = false, swatch: Int? = null, icon: String? = null, onClick: () -> Unit) {
        val h = holder()
        hairline(h, if (icon != null || swatch != null) dp(66) else dp(16))
        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(16), dp(12), dp(14), dp(12))
        leading(row, icon, swatch)
        row.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (value != null) {
            val v = TextView(activity)
            v.text = value
            v.textSize = 14f
            v.setTextColor(p.accent)
            v.setPadding(dp(10), 0, 0, 0)
            row.addView(v)
            val arrow = TextView(activity)
            arrow.text = "›"
            arrow.textSize = 22f
            arrow.setTextColor(p.sub)
            arrow.setPadding(dp(6), 0, 0, 0)
            row.addView(arrow)
        }
        row.isClickable = true
        pressFeedback(row)
        row.setOnClickListener {
            row.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (!keepOpen) dialog.dismiss()
            onClick()
        }
        h.addView(row)
    }

    /** A row with a switch. */
    fun toggle(title: String, subtitle: String? = null, checked: Boolean, icon: String? = null, onChange: (Boolean) -> Unit) {
        val h = holder()
        hairline(h, if (icon != null) dp(66) else dp(16))
        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(16), dp(10), dp(14), dp(10))
        leading(row, icon, null)
        row.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(activity)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.trackTintList = ColorStateList(states, intArrayOf((p.accent and 0x00FFFFFF) or 0xB0000000.toInt(), (p.sub and 0x00FFFFFF) or 0x55000000))
        sw.thumbTintList = ColorStateList(states, intArrayOf(p.accent, 0xFFFFFFFF.toInt()))
        sw.isChecked = checked
        sw.setOnCheckedChangeListener { v, on ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onChange(on)
        }
        row.addView(sw)
        pressFeedback(row)
        row.setOnClickListener { sw.toggle() }
        h.addView(row)
    }

    /** A row of round buttons to pick a category from; the one named [selected] is lit. [onSelect] gets the name tapped. */
    fun chips(labels: List<String>, selected: String, onSelect: (String) -> Unit) {
        val scroller = HorizontalScrollView(activity)
        scroller.isHorizontalScrollBarEnabled = false
        val line = LinearLayout(activity)
        line.orientation = LinearLayout.HORIZONTAL
        line.setPadding(dp(14), dp(10), dp(14), dp(6))
        val views = ArrayList<TextView>()
        fun paint(current: String) {
            for (v in views) {
                val on = v.text.toString() == current
                val shape = GradientDrawable()
                shape.cornerRadius = dp(18).toFloat()
                shape.setColor(if (on) p.accent else cardColour)
                shape.setStroke(dp(1).coerceAtLeast(1), if (on) p.accent else border)
                v.background = shape
                v.setTextColor(if (on) p.onAccent else p.text)
            }
        }
        for (label in labels) {
            val t = TextView(activity)
            t.text = label
            t.textSize = 14f
            t.setPadding(dp(14), dp(8), dp(14), dp(8))
            t.setOnClickListener {
                t.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                paint(label)
                onSelect(label)
            }
            views.add(t)
            line.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        }
        paint(selected)
        scroller.addView(line)
        target.addView(scroller)
    }

    fun divider() {
        hairline(holder(), dp(16))
    }

    fun close() = dialog.dismiss()
}

/** Shows a sheet that slides up from the bottom, with rounded corners in the theme's colours; its groups then slide in one by one. */
fun showSheet(activity: Activity, p: Palette, title: String, content: SheetBuilder.() -> Unit): Dialog {
    val dialog = Dialog(activity)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val density = activity.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val builder = SheetBuilder(activity, p, dialog)
    builder.content()

    val panel = LinearLayout(activity)
    panel.orientation = LinearLayout.VERTICAL
    val shape = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(mix(p.panel, p.text, 0.05f), p.panel))
    val r = dp(28).toFloat()
    shape.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    shape.setStroke(dp(1).coerceAtLeast(1), (p.sub and 0x00FFFFFF) or 0x30000000)
    panel.background = shape

    val grip = View(activity)
    val gripShape = GradientDrawable()
    gripShape.cornerRadius = dp(2).toFloat()
    gripShape.setColor((p.sub and 0x00FFFFFF) or 0x77000000)
    grip.background = gripShape
    panel.addView(grip, LinearLayout.LayoutParams(dp(42), dp(5)).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        topMargin = dp(10)
    })

    val heading = TextView(activity)
    heading.text = title
    heading.textSize = 26f
    heading.setTypeface(heading.typeface, Typeface.BOLD)
    heading.setTextColor(p.text)
    heading.setPadding(dp(24), dp(14), dp(20), dp(2))
    panel.addView(heading)

    val scroller = ScrollView(activity)
    scroller.addView(builder.column)
    scroller.setPadding(0, 0, 0, dp(32))
    scroller.clipToPadding = false
    scroller.isVerticalScrollBarEnabled = false
    panel.addView(scroller, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    dialog.setContentView(panel)
    val w = dialog.window
    if (w != null) {
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        w.setGravity(Gravity.BOTTOM)
        w.setWindowAnimations(android.R.style.Animation_InputMethod)
        w.setDimAmount(0.6f)
    }
    for (v in builder.animated) {
        v.alpha = 0f
        v.translationY = dp(22).toFloat()
    }
    dialog.show()
    builder.animated.forEachIndexed { i, v ->
        v.animate().alpha(1f).translationY(0f).setStartDelay(70L + i * 45L).setDuration(320).setInterpolator(DecelerateInterpolator(1.6f)).start()
    }
    return dialog
}
