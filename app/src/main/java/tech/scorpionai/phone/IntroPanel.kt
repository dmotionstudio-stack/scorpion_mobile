package tech.scorpionai.phone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** A thin line that fills from the left as an install goes on (or a short piece that slides along it while the end is not known). */
private class Rule(context: Context, private val p: Palette) : View(context) {
    var fraction = 0f
        set(value) {
            field = value
            invalidate()
        }
    var unknown = true
        set(value) {
            field = value
            invalidate()
        }
    private var slide = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mover = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1500
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            slide = it.animatedValue as Float
            if (unknown) invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        mover.start()
    }

    override fun onDetachedFromWindow() {
        mover.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.color = (p.sub and 0x00FFFFFF) or 0x44000000
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = p.accent
        if (unknown) {
            val len = w * 0.3f
            val x = -len + (w + len) * slide
            canvas.drawRect(x.coerceAtLeast(0f), 0f, (x + len).coerceAtMost(w), h, paint)
        } else {
            canvas.drawRect(0f, 0f, w * fraction.coerceIn(0f, 1f), h, paint)
        }
    }
}

/**
 * A short introduction to the app that is shown while a model is being installed (copied out of the app, or downloaded): the cards change by
 * themselves, a tap goes to the next one, and the progress is shown under them. When the model is ready the button says Start.
 */
class IntroPanel(context: Context, private val p: Palette, private val whenClosed: () -> Unit) : FrameLayout(context) {
    private val cards = listOf(
        "Private by design" to "Scorpion runs an AI model on this phone. What you say stays here, and once a model is installed it works with no internet at all.",
        "Talk to it" to "Tap the orb and speak, or turn on Always listening in the menu and say \"Hey Scorpion\". Answers can be read aloud while they are being written.",
        "Photos, documents, timers" to "Press + to ask about a photo or a PDF. Say \"set a timer for 10 minutes\", or ask a sum or a date: those answers are exact, and come at once.",
        "An orb, or a humanoid" to "In the menu, Orb look switches between a 3D orb and a glowing humanoid, and Orb screen makes it fill the whole phone.",
        "Choose your model" to "In the menu, Model lets you download larger, more accurate ones (use Wi-Fi), sorted by size, accuracy, speed and more. Bigger models answer better but more slowly.",
        "Make it yours" to "Six colour themes, the colour of the orb, the voice and its speed, and the welcome animation are all in the menu.",
    )

    private val handler = Handler(Looper.getMainLooper())
    private var index = 0
    private var busy = true
    private val cardBox = LinearLayout(context)
    private val counter = TextView(context)
    private val titleView = TextView(context)
    private val bodyView = TextView(context)
    private val statusView = TextView(context)
    private val rule = Rule(context, p)
    private val button = TextView(context)
    private val advance = object : Runnable {
        override fun run() {
            next()
            handler.postDelayed(this, 6000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    init {
        setBackgroundColor(p.bg)
        isClickable = true

        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(28), dp(56), dp(28), dp(40))

        column.addView(LogoView(context, p), LinearLayout.LayoutParams(dp(52), dp(52)).apply { bottomMargin = dp(18) })
        val heading = TextView(context)
        heading.text = "WELCOME TO SCORPION"
        heading.typeface = Fonts.monoMedium
        heading.textSize = 11.5f
        heading.letterSpacing = 0.2f
        heading.setTextColor(p.accentText)
        column.addView(heading)

        cardBox.orientation = LinearLayout.VERTICAL
        cardBox.setPadding(0, dp(40), 0, dp(16))
        counter.typeface = Fonts.mono
        counter.textSize = 12f
        counter.setTextColor(p.sub)
        titleView.typeface = Fonts.display
        titleView.textSize = 40f
        titleView.setTextColor(p.text)
        titleView.setPadding(0, dp(10), 0, 0)
        bodyView.typeface = Fonts.body
        bodyView.textSize = 17f
        bodyView.setLineSpacing(0f, 1.2f)
        bodyView.setTextColor(p.sub)
        bodyView.setPadding(0, dp(18), 0, 0)
        cardBox.addView(counter)
        cardBox.addView(titleView)
        cardBox.addView(bodyView)
        cardBox.setOnClickListener {
            next()
            handler.removeCallbacks(advance)
            handler.postDelayed(advance, 6000)
        }
        column.addView(cardBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        statusView.typeface = Fonts.mono
        statusView.textSize = 12f
        statusView.setTextColor(p.text)
        statusView.text = "Getting ready ..."
        column.addView(statusView)
        column.addView(rule, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply { topMargin = dp(12) })

        button.typeface = Fonts.monoMedium
        button.textSize = 12f
        button.letterSpacing = 0.14f
        button.text = "HIDE"
        button.setPadding(dp(22), dp(12), dp(22), dp(12))
        button.setOnClickListener { close() }
        styleButton()
        column.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(24) })

        addView(column, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        showCard()
    }

    private fun styleButton() {
        val shape = GradientDrawable()
        shape.cornerRadius = dp(2).toFloat()
        shape.setColor(if (busy) Color.TRANSPARENT else p.accent)
        shape.setStroke(dp(1), if (busy) (p.sub and 0x00FFFFFF) or 0x88000000.toInt() else p.accent)
        button.background = shape
        button.setTextColor(if (busy) p.text else p.onAccent)
    }

    private fun showCard() {
        counter.text = "%d / %d".format(index + 1, cards.size)
        titleView.text = cards[index].first
        bodyView.text = cards[index].second
    }

    private fun next() {
        cardBox.animate().alpha(0f).setDuration(200).withEndAction {
            index = (index + 1) % cards.size
            showCard()
            cardBox.animate().alpha(1f).setDuration(300).start()
        }.start()
    }

    /** Starts the cards changing. */
    fun start() {
        handler.postDelayed(advance, 6000)
    }

    fun setStatus(text: String) {
        statusView.text = text
    }

    /** How far the install is, 0 to 1 (or below 0 when that is not known). */
    fun setProgress(fraction: Float) {
        if (fraction < 0f) {
            rule.unknown = true
        } else {
            rule.unknown = false
            rule.fraction = fraction
        }
    }

    /** The model is ready: the button becomes Start. */
    fun finished(text: String) {
        busy = false
        statusView.text = text
        rule.unknown = false
        rule.fraction = 1f
        button.text = "START"
        styleButton()
    }

    /** It did not work: say so, and the button closes the panel. */
    fun failed(text: String) {
        busy = false
        statusView.text = text
        rule.unknown = false
        rule.fraction = 0f
        button.text = "CLOSE"
        styleButton()
    }

    fun close() {
        handler.removeCallbacksAndMessages(null)
        animate().alpha(0f).setDuration(250).withEndAction {
            (parent as? ViewGroup)?.removeView(this)
            whenClosed()
        }.start()
    }
}
