package tech.scorpionai.phone

import android.graphics.Typeface
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan

/** What [Markdown] found, as styled text for the screen. [density] is the phone's (pixels in a dp). */
fun richText(s: Markdown.Styled, p: Palette, density: Float): CharSequence {
    val out = SpannableString(s.text)
    fun dp(v: Int) = (v * density).toInt()
    for (m in s.marks) {
        fun put(span: Any) = out.setSpan(span, m.start, m.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        fun mono() = put(if (Build.VERSION.SDK_INT >= 28) TypefaceSpan(Fonts.mono) else TypefaceSpan("monospace"))
        when (m.kind) {
            Markdown.Kind.BOLD -> put(StyleSpan(Typeface.BOLD))
            Markdown.Kind.ITALIC -> put(StyleSpan(Typeface.ITALIC))
            Markdown.Kind.STRIKE -> put(StrikethroughSpan())
            Markdown.Kind.CODE -> {
                mono()
                put(BackgroundColorSpan(p.line))
            }
            Markdown.Kind.BLOCK -> {
                mono()
                put(RelativeSizeSpan(0.85f))
                put(BackgroundColorSpan(p.line))
                put(LeadingMarginSpan.Standard(dp(8)))
            }
            Markdown.Kind.HEADING -> {
                put(RelativeSizeSpan(when (m.level) { 1 -> 1.35f; 2 -> 1.22f; else -> 1.1f }))
                put(StyleSpan(Typeface.BOLD))
            }
            Markdown.Kind.ITEM -> put(LeadingMarginSpan.Standard(dp(14 * m.level), dp(14 * m.level + 16)))
            Markdown.Kind.QUOTE -> put(QuoteSpan(p.accent))
        }
    }
    return out
}
