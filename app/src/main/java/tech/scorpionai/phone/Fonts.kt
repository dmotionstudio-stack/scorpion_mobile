package tech.scorpionai.phone

import android.content.Context
import android.graphics.Typeface

/**
 * The three typefaces of the app (all under the SIL Open Font Licence, files and licences in assets/fonts): DM Serif Display for headings and
 * the answers over the orb, IBM Plex Sans for reading, and IBM Plex Mono for labels, values and small print.
 */
object Fonts {
    var display: Typeface = Typeface.SERIF
        private set
    var displayItalic: Typeface = Typeface.SERIF
        private set
    var body: Typeface = Typeface.DEFAULT
        private set
    var bodyMedium: Typeface = Typeface.DEFAULT_BOLD
        private set
    var mono: Typeface = Typeface.MONOSPACE
        private set
    var monoMedium: Typeface = Typeface.MONOSPACE
        private set

    fun load(context: Context) {
        val a = context.assets
        try {
            display = Typeface.createFromAsset(a, "fonts/DMSerifDisplay-Regular.ttf")
            displayItalic = Typeface.createFromAsset(a, "fonts/DMSerifDisplay-Italic.ttf")
            mono = Typeface.createFromAsset(a, "fonts/IBMPlexMono-Regular.ttf")
            monoMedium = Typeface.createFromAsset(a, "fonts/IBMPlexMono-Medium.ttf")
            // IBM Plex Sans is one variable file: the weights are set when the typeface is made.
            body = Typeface.Builder(a, "fonts/IBMPlexSans.ttf").setFontVariationSettings("'wght' 400").build() ?: Typeface.DEFAULT
            bodyMedium = Typeface.Builder(a, "fonts/IBMPlexSans.ttf").setFontVariationSettings("'wght' 560").build() ?: Typeface.DEFAULT_BOLD
        } catch (_: Exception) {
            // The system fonts stay: the app looks plainer, and works.
        }
    }
}
