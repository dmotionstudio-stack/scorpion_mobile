package tech.scorpionai.phone

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * A short introduction to the app that is shown while a model is being installed (copied out of the app, or downloaded): the cards change
 * by themselves, a tap goes to the next one, and the progress is shown under them. When the model is ready the button says Start.
 */
class IntroPanel(context: Context, private val p: Palette, private val whenClosed: () -> Unit) : FrameLayout(context) {
    private val cards = listOf(
        "Private by design" to "Scorpion runs an AI model on this phone. What you say stays here, and once a model is installed it works with no internet at all.",
        "Talk to it" to "Tap the orb and speak, or turn on Always listening in the menu and say \"Hey Scorpion\". Answers can be read aloud while they are being written.",
        "An orb, or a humanoid" to "In the menu, Orb look switches between a 3D orb and a glowing humanoid, and Orb screen makes it fill the whole phone.",
        "Choose your model" to "A model comes built in. In the menu, Model lets you download larger, more accurate ones (use Wi-Fi), sorted by size, accuracy, speed and more. Bigger models answer better but more slowly.",
        "Make it yours" to "Eight colour themes, the colour of the orb, the speed of the voice and the welcome animation are all in the menu.",
    )

    private val handler = Handler(Looper.getMainLooper())
    private var index = 0
    private var busy = true
    private val cardBox = LinearLayout(context)
    private val titleView = TextView(context)
    private val bodyView = TextView(context)
    private val dots = LinearLayout(context)
    private val statusView = TextView(context)
    private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private val button = Button(context)
    private val advance = object : Runnable {
        override fun run() {
            next()
            handler.postDelayed(this, 5500)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    init {
        setBackgroundColor(p.bg)
        isClickable = true

        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER_HORIZONTAL
        column.setPadding(dp(28), dp(56), dp(28), dp(36))

        val heading = TextView(context)
        heading.text = "WELCOME TO SCORPION"
        heading.textSize = 13f
        heading.letterSpacing = 0.2f
        heading.setTextColor(p.accent)
        column.addView(heading)

        cardBox.orientation = LinearLayout.VERTICAL
        cardBox.setPadding(0, dp(32), 0, dp(16))
        titleView.textSize = 26f
        titleView.setTypeface(titleView.typeface, Typeface.BOLD)
        titleView.setTextColor(p.text)
        bodyView.textSize = 17f
        bodyView.setLineSpacing(0f, 1.15f)
        bodyView.setTextColor(p.sub)
        bodyView.setPadding(0, dp(12), 0, 0)
        cardBox.addView(titleView)
        cardBox.addView(bodyView)
        cardBox.setOnClickListener {
            next()
            handler.removeCallbacks(advance)
            handler.postDelayed(advance, 5500)
        }
        column.addView(cardBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        dots.orientation = LinearLayout.HORIZONTAL
        dots.gravity = Gravity.CENTER
        column.addView(dots, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(24) })

        statusView.textSize = 14f
        statusView.setTextColor(p.text)
        statusView.gravity = Gravity.CENTER
        statusView.text = "Getting ready ..."
        column.addView(statusView)
        bar.max = 1000
        bar.isIndeterminate = true
        bar.progressTintList = android.content.res.ColorStateList.valueOf(p.accent)
        bar.indeterminateTintList = android.content.res.ColorStateList.valueOf(p.accent)
        column.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(10) })

        styleButton()
        button.text = "Hide"
        button.setOnClickListener { close() }
        column.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })

        addView(column, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        showCard()
    }

    private fun styleButton() {
        val shape = GradientDrawable()
        shape.cornerRadius = dp(22).toFloat()
        shape.setColor(if (busy) p.panel else p.accent)
        button.background = shape
        button.setTextColor(if (busy) p.text else p.onAccent)
        button.isAllCaps = false
        button.setPadding(dp(28), dp(8), dp(28), dp(8))
    }

    private fun showCard() {
        titleView.text = cards[index].first
        bodyView.text = cards[index].second
        dots.removeAllViews()
        for (i in cards.indices) {
            val dot = View(context)
            val shape = GradientDrawable()
            shape.shape = GradientDrawable.OVAL
            shape.setColor(if (i == index) p.accent else (p.sub and 0x00FFFFFF or 0x55000000))
            dot.background = shape
            dots.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
    }

    private fun next() {
        cardBox.animate().alpha(0f).setDuration(180).withEndAction {
            index = (index + 1) % cards.size
            showCard()
            cardBox.animate().alpha(1f).setDuration(260).start()
        }.start()
    }

    /** Starts the cards changing. */
    fun start() {
        handler.postDelayed(advance, 5500)
    }

    fun setStatus(text: String) {
        statusView.text = text
    }

    /** How far the install is, 0 to 1 (or below 0 when that is not known). */
    fun setProgress(fraction: Float) {
        if (fraction < 0f) {
            bar.isIndeterminate = true
        } else {
            bar.isIndeterminate = false
            bar.progress = (fraction.coerceIn(0f, 1f) * 1000).toInt()
        }
    }

    /** The model is ready: the button becomes Start. */
    fun finished(text: String) {
        busy = false
        statusView.text = text
        bar.isIndeterminate = false
        bar.progress = 1000
        button.text = "Start"
        styleButton()
    }

    /** It did not work: say so, and the button closes the panel. */
    fun failed(text: String) {
        busy = false
        statusView.text = text
        bar.isIndeterminate = false
        bar.progress = 0
        button.text = "Close"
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
