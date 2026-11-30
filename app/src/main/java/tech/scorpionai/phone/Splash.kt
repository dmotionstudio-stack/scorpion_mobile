package tech.scorpionai.phone

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The welcome when the app opens: the name sets in large serif type, a line is drawn under it, and a small caption appears; then it all fades
 * away. A tap skips it.
 */
class Splash(context: Context, private val p: Palette, private val whenDone: () -> Unit) : FrameLayout(context) {
    private val mark = LogoView(context, p)
    private val title = TextView(context)
    private val line = View(context)
    private val caption = TextView(context)
    private var finished = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    init {
        setBackgroundColor(p.bg)
        isClickable = true
        setOnClickListener { finish() }

        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL

        mark.alpha = 0f
        mark.scaleX = 0.8f
        mark.scaleY = 0.8f
        column.addView(mark, LinearLayout.LayoutParams(dp(96), dp(96)).apply { bottomMargin = dp(18) })

        title.text = "Scorpion"
        title.typeface = Fonts.display
        title.textSize = 62f
        title.setTextColor(p.text)
        title.alpha = 0f
        title.translationY = dp(14).toFloat()
        column.addView(title)

        line.setBackgroundColor(p.accent)
        line.pivotX = 0f
        line.scaleX = 0f
        column.addView(line, LinearLayout.LayoutParams(dp(112), dp(2)).apply { topMargin = dp(10) })

        caption.text = "PRIVATE AI, ON THIS PHONE"
        caption.typeface = Fonts.mono
        caption.textSize = 11f
        caption.letterSpacing = 0.22f
        caption.setTextColor(p.sub)
        caption.alpha = 0f
        column.addView(caption, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })

        addView(column, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun play() {
        val ease = DecelerateInterpolator(1.8f)
        mark.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(650).setInterpolator(ease).start()
        title.animate().alpha(1f).translationY(0f).setDuration(750).setInterpolator(ease).start()
        line.animate().scaleX(1f).setStartDelay(380).setDuration(700).setInterpolator(ease).start()
        caption.animate().alpha(1f).setStartDelay(800).setDuration(600).start()
        postDelayed({ finish() }, 2300)
    }

    private fun finish() {
        if (finished) return
        finished = true
        isClickable = false
        animate().alpha(0f).setStartDelay(0).setDuration(420).withEndAction {
            (parent as? ViewGroup)?.removeView(this)
            whenDone()
        }.start()
    }
}
