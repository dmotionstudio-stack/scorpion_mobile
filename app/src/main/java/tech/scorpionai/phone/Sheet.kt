package tech.scorpionai.phone

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** A flat switch: a rectangular track with a square thumb, in the colours of the theme (the stock switch looks like every other app's). */
class FlatSwitch(context: Context, private val p: Palette, checked: Boolean) : View(context) {
    var isOn: Boolean = checked
        private set
    private var progress = if (checked) 1f else 0f
    var onChange: (Boolean) -> Unit = {}
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = context.resources.displayMetrics.density

    init {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO // the whole row is the switch for a screen reader
        setOnClickListener { toggle() }
    }

    fun toggle() {
        isOn = !isOn
        ValueAnimator.ofFloat(progress, if (isOn) 1f else 0f).apply {
            duration = 140
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        onChange(isOn)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension((46 * d).toInt(), (26 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val line = 1.5f * d
        val track = RectF(line / 2, line / 2, w - line / 2, h - line / 2)
        // The track: an outline, filled with the accent when it is on.
        paint.style = Paint.Style.FILL
        paint.color = if (progress > 0.5f) p.accent else Color.TRANSPARENT
        canvas.drawRoundRect(track, 3 * d, 3 * d, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = line
        paint.color = if (progress > 0.5f) p.accent else p.sub
        canvas.drawRoundRect(track, 3 * d, 3 * d, paint)
        // The thumb: a small square that slides.
        val size = h - 8 * d
        val left = 4 * d + (w - size - 8 * d) * progress
        paint.style = Paint.Style.FILL
        paint.color = if (progress > 0.5f) p.onAccent else p.sub
        canvas.drawRoundRect(RectF(left, 4 * d, left + size, 4 * d + size), 2 * d, 2 * d, paint)
    }
}

/**
 * The rows of a page of the menu: numbered sections with a serif title, plain rows ruled by hairlines, a title with a line under it, and a value in
 * monospace on the right. No cards, no icons.
 */
class SheetBuilder(private val activity: Activity, private val p: Palette, private val dialog: Dialog) {
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    /** Where new rows go: the page itself, or a region of it that can be refilled (see [region] and [into]). */
    private var target: LinearLayout = column
    private var sections = 0

    private val rule = p.line
    private val pressed = p.panel

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    /** A part of the page whose rows can be replaced later (the list under a row of tags). */
    fun region(): LinearLayout {
        val r = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        target.addView(r)
        return r
    }

    /** Adds the rows made by [block] into [r] instead of at the end of the page. */
    fun into(r: LinearLayout, block: SheetBuilder.() -> Unit) {
        val before = target
        target = r
        try {
            block()
        } finally {
            target = before
        }
    }

    private fun hairline(startMargin: Int = 0) {
        val v = View(activity)
        v.setBackgroundColor(rule)
        target.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = startMargin })
    }

    /** A section: its number, its name in serif italic, and a rule under it. */
    fun section(text: String) {
        sections++
        val line = LinearLayout(activity)
        line.orientation = LinearLayout.HORIZONTAL
        line.gravity = Gravity.BOTTOM
        line.setPadding(dp(24), dp(30), dp(24), dp(10))
        val n = TextView(activity)
        n.text = "%02d".format(sections)
        n.typeface = Fonts.mono
        n.textSize = 12f
        n.setTextColor(p.accentText)
        n.setPadding(0, 0, dp(12), dp(5))
        val t = TextView(activity)
        t.text = text
        t.typeface = Fonts.displayItalic
        t.textSize = 24f
        t.setTextColor(p.text)
        n.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        if (Build.VERSION.SDK_INT >= 28) t.isAccessibilityHeading = true
        line.addView(n)
        line.addView(t)
        target.addView(line)
        hairline()
    }

    /** A line of explanation. */
    fun note(text: String) {
        val t = TextView(activity)
        t.text = text
        t.typeface = Fonts.body
        t.textSize = 13f
        t.setLineSpacing(0f, 1.15f)
        t.setTextColor(p.sub)
        t.setPadding(dp(24), dp(12), dp(24), dp(6))
        target.addView(t)
    }

    private fun texts(title: String, subtitle: String?): LinearLayout {
        val col = LinearLayout(activity)
        col.orientation = LinearLayout.VERTICAL
        val t = TextView(activity)
        t.text = title
        t.typeface = Fonts.bodyMedium
        t.textSize = 16.5f
        t.setTextColor(p.text)
        col.addView(t)
        if (subtitle != null) {
            val s = TextView(activity)
            s.text = subtitle
            s.typeface = Fonts.body
            s.textSize = 13f
            s.setLineSpacing(0f, 1.1f)
            s.setTextColor(p.sub)
            s.setPadding(0, dp(3), 0, 0)
            col.addView(s)
        }
        return col
    }

    private fun pressFeedback(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> view.setBackgroundColor(pressed)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.background = null
            }
            false
        }
    }

    /** A tappable row: a title with a smaller line under it, a value in monospace and an arrow on the right. The page closes first unless [keepOpen]. */
    fun row(title: String, subtitle: String? = null, value: String? = null, keepOpen: Boolean = false, swatch: Int? = null, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(24), dp(15), dp(20), dp(15))
        if (swatch != null) {
            // A square chip of the colour this row picks.
            val chip = View(activity)
            val shape = GradientDrawable()
            shape.setColor(swatch)
            shape.cornerRadius = dp(2).toFloat()
            shape.setStroke(dp(1), rule)
            chip.background = shape
            row.addView(chip, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(16) })
        }
        row.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (value != null) {
            val v = TextView(activity)
            v.text = value
            v.typeface = Fonts.mono
            v.textSize = 12.5f
            v.setTextColor(p.accentText)
            v.setPadding(dp(12), 0, 0, 0)
            row.addView(v)
            val arrow = TextView(activity)
            arrow.text = "→"
            arrow.typeface = Fonts.mono
            arrow.textSize = 14f
            arrow.setTextColor(p.sub)
            arrow.setPadding(dp(8), 0, 0, 0)
            arrow.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            row.addView(arrow)
        }
        row.isClickable = true
        pressFeedback(row)
        row.setOnClickListener {
            if (!keepOpen) dialog.dismiss()
            onClick()
        }
        if (onHold != null) row.setOnLongClickListener {
            onHold()
            true
        }
        target.addView(row)
        hairline(dp(24))
    }

    /** A row with a flat switch. */
    fun toggle(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(activity)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(24), dp(13), dp(20), dp(13))
        row.addView(texts(title, subtitle), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = FlatSwitch(activity, p, checked)
        sw.onChange = onChange
        row.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(14) })
        pressFeedback(row)
        row.setOnClickListener { sw.toggle() }
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Switch::class.java.name
                info.isCheckable = true
                @Suppress("DEPRECATION")
                info.isChecked = sw.isOn
            }
        }
        target.addView(row)
        hairline(dp(24))
    }

    /** A row of tags to pick a category from, as flat labels; the one named [selected] is filled. [onSelect] gets the name tapped. */
    fun chips(labels: List<String>, selected: String, onSelect: (String) -> Unit) {
        val scroller = HorizontalScrollView(activity)
        scroller.isHorizontalScrollBarEnabled = false
        val line = LinearLayout(activity)
        line.orientation = LinearLayout.HORIZONTAL
        line.setPadding(dp(24), dp(16), dp(24), dp(4))
        val views = ArrayList<TextView>()
        fun paint(current: String) {
            for (v in views) {
                val on = v.text.toString().equals(current, ignoreCase = true)
                val shape = GradientDrawable()
                shape.cornerRadius = dp(2).toFloat()
                shape.setColor(if (on) p.accent else Color.TRANSPARENT)
                shape.setStroke(dp(1), if (on) p.accent else rule)
                v.background = shape
                v.setTextColor(if (on) p.onAccent else p.text)
            }
        }
        for (label in labels) {
            val t = TextView(activity)
            t.text = label.uppercase()
            t.typeface = Fonts.monoMedium
            t.textSize = 11.5f
            t.letterSpacing = 0.08f
            t.setPadding(dp(12), dp(8), dp(12), dp(8))
            t.setOnClickListener {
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

    /** A line to type in; [onText] gets what is in it after every change. */
    fun field(hint: String, onText: (String) -> Unit) {
        val e = EditText(activity)
        e.hint = hint
        e.typeface = Fonts.body
        e.textSize = 16f
        e.setSingleLine()
        e.setTextColor(p.text)
        e.setHintTextColor(p.sub)
        e.setPadding(dp(14), dp(12), dp(14), dp(12))
        val box = GradientDrawable()
        box.cornerRadius = dp(3).toFloat()
        box.setStroke(dp(1), rule)
        e.background = box
        e.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = onText(s.toString())
        })
        target.addView(e, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(24), dp(16), dp(24), dp(4)) })
    }

    fun divider() {
        hairline(dp(24))
    }

    fun close() = dialog.dismiss()
}

/**
 * Shows a page of the menu: it fills the screen, with the title in serif and a Close at the top right. The phone's Back goes to the page it was
 * opened from ([back]); [scroll] remembers how far down the page was.
 */
fun showSheet(activity: Activity, p: Palette, title: String, back: (() -> Unit)? = null, scroll: SheetScroll? = null, content: SheetBuilder.() -> Unit): Dialog {
    val dialog = Dialog(activity, android.R.style.Theme_Material_NoActionBar)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val density = activity.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()

    val builder = SheetBuilder(activity, p, dialog)
    builder.content()
    // On a tablet the page is a column in the middle, not stretched across the whole screen.
    val pageWidth = if (activity.resources.configuration.smallestScreenWidthDp >= 600) dp(680) else ViewGroup.LayoutParams.MATCH_PARENT
    fun centred(h: Int) = LinearLayout.LayoutParams(pageWidth, h).apply { gravity = Gravity.CENTER_HORIZONTAL }

    val page = LinearLayout(activity)
    page.orientation = LinearLayout.VERTICAL
    page.setBackgroundColor(p.bg)
    // Room for the status bar and the navigation bar (the page is drawn edge to edge).
    page.setOnApplyWindowInsetsListener { v, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        } else {
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
        }
        insets
    }

    val top = LinearLayout(activity)
    top.orientation = LinearLayout.HORIZONTAL
    top.gravity = Gravity.BOTTOM
    top.setPadding(dp(24), dp(22), dp(24), dp(14))
    val heading = TextView(activity)
    heading.text = title
    heading.typeface = Fonts.display
    heading.textSize = 38f
    heading.setTextColor(p.text)
    top.addView(heading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    val closeText = TextView(activity)
    closeText.text = "CLOSE"
    closeText.typeface = Fonts.monoMedium
    closeText.textSize = 12f
    closeText.letterSpacing = 0.12f
    closeText.setTextColor(p.accentText)
    closeText.setPadding(dp(12), dp(12), 0, dp(12))
    closeText.setOnClickListener { dialog.dismiss() }
    top.addView(closeText)
    page.addView(top, centred(ViewGroup.LayoutParams.WRAP_CONTENT))
    val rule = View(activity)
    rule.setBackgroundColor(p.text and 0x00FFFFFF or 0x66000000)
    page.addView(rule, centred(dp(2)).apply { setMargins(dp(24), 0, dp(24), 0) })

    val scroller = ScrollView(activity)
    scroller.addView(builder.column)
    scroller.setPadding(0, 0, 0, dp(40))
    if (scroll != null) {
        scroller.post { scroller.scrollTo(0, scroll.y) }
        dialog.setOnDismissListener { scroll.y = scroller.scrollY }
    }
    if (back != null) dialog.setOnCancelListener { back() }
    scroller.clipToPadding = false
    scroller.isVerticalScrollBarEnabled = false
    page.addView(scroller, LinearLayout.LayoutParams(pageWidth, 0, 1f).apply { gravity = Gravity.CENTER_HORIZONTAL })

    dialog.setContentView(page)
    val w = dialog.window
    if (w != null) {
        w.setBackgroundDrawable(ColorDrawable(p.bg))
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        w.setGravity(Gravity.BOTTOM)
        w.setWindowAnimations(android.R.style.Animation_Activity)
    }
    dialog.show()
    return dialog
}

/** How far down a page of the menu was when it closed. */
class SheetScroll(var y: Int = 0)
