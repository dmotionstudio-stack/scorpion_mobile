package tech.scorpionai.phone

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** The rows of a bottom sheet (the app's menu and its pickers). */
class SheetBuilder(private val activity: Activity, private val p: Palette, private val dialog: Dialog) {
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    /** A small heading that starts a group of rows. */
    fun section(text: String) {
        val t = TextView(activity)
        t.text = text.uppercase()
        t.textSize = 12f
        t.letterSpacing = 0.12f
        t.setTextColor(p.accent)
        t.setPadding(dp(20), dp(18), dp(20), dp(4))
        column.addView(t)
    }

    /** A line of explanation. */
    fun note(text: String) {
        val t = TextView(activity)
        t.text = text
        t.textSize = 13f
        t.setTextColor(p.sub)
        t.setPadding(dp(20), dp(4), dp(20), dp(8))
        column.addView(t)
    }

    /** A tappable row: a title, a smaller line under it, and a value on the right. The sheet closes first unless [keepOpen]. */
    fun row(title: String, subtitle: String? = null, value: String? = null, keepOpen: Boolean = false, swatch: Int? = null, onClick: () -> Unit) {
        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(20), dp(12), dp(20), dp(12))
        if (swatch != null) {
            // A round dot of the colour this row picks.
            val dot = View(activity)
            val shape = GradientDrawable()
            shape.shape = GradientDrawable.OVAL
            shape.setColor(swatch)
            shape.setStroke(dp(1), p.sub and 0x00FFFFFF or 0x55000000)
            dot.background = shape
            row.addView(dot, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(14) })
        }
        val texts = LinearLayout(activity)
        texts.orientation = LinearLayout.VERTICAL
        val t = TextView(activity)
        t.text = title
        t.textSize = 16f
        t.setTextColor(p.text)
        texts.addView(t)
        if (subtitle != null) {
            val s = TextView(activity)
            s.text = subtitle
            s.textSize = 13f
            s.setTextColor(p.sub)
            texts.addView(s)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (value != null) {
            val v = TextView(activity)
            v.text = value
            v.textSize = 14f
            v.setTextColor(p.accent)
            v.setPadding(dp(12), 0, 0, 0)
            row.addView(v)
        }
        row.isClickable = true
        row.setOnClickListener {
            if (!keepOpen) dialog.dismiss()
            onClick()
        }
        column.addView(row)
    }

    /** A row with a switch. */
    fun toggle(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(20), dp(10), dp(20), dp(10))
        val texts = LinearLayout(activity)
        texts.orientation = LinearLayout.VERTICAL
        val t = TextView(activity)
        t.text = title
        t.textSize = 16f
        t.setTextColor(p.text)
        texts.addView(t)
        if (subtitle != null) {
            val s = TextView(activity)
            s.text = subtitle
            s.textSize = 13f
            s.setTextColor(p.sub)
            texts.addView(s)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(activity)
        sw.isChecked = checked
        sw.setOnCheckedChangeListener { _, on -> onChange(on) }
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        column.addView(row)
    }

    fun divider() {
        val v = View(activity)
        v.setBackgroundColor(p.sub and 0x00FFFFFF or 0x22000000)
        column.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { setMargins(dp(20), dp(6), dp(20), dp(6)) })
    }

    fun close() = dialog.dismiss()
}

/** Shows a sheet that slides up from the bottom, with rounded corners in the theme's colours. */
fun showSheet(activity: Activity, p: Palette, title: String, content: SheetBuilder.() -> Unit): Dialog {
    val dialog = Dialog(activity)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val density = activity.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val builder = SheetBuilder(activity, p, dialog)
    builder.content()

    val panel = LinearLayout(activity)
    panel.orientation = LinearLayout.VERTICAL
    val shape = GradientDrawable()
    shape.setColor(p.panel)
    val r = dp(24).toFloat()
    shape.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    panel.background = shape

    val grip = View(activity)
    val gripShape = GradientDrawable()
    gripShape.cornerRadius = dp(2).toFloat()
    gripShape.setColor(p.sub and 0x00FFFFFF or 0x66000000)
    grip.background = gripShape
    panel.addView(grip, LinearLayout.LayoutParams(dp(40), dp(4)).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        topMargin = dp(10)
    })

    val heading = TextView(activity)
    heading.text = title
    heading.textSize = 20f
    heading.setTextColor(p.text)
    heading.setPadding(dp(20), dp(12), dp(20), dp(4))
    panel.addView(heading)

    val scroller = ScrollView(activity)
    scroller.addView(builder.column)
    scroller.setPadding(0, 0, 0, dp(28))
    scroller.clipToPadding = false
    panel.addView(scroller, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    dialog.setContentView(panel)
    val w = dialog.window
    if (w != null) {
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        w.setGravity(Gravity.BOTTOM)
        w.setWindowAnimations(android.R.style.Animation_InputMethod)
        w.setDimAmount(0.55f)
    }
    dialog.show()
    return dialog
}
