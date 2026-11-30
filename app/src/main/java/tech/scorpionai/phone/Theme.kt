package tech.scorpionai.phone

/** The colours of the app. [accentHex] is also what the orb is tinted with when it follows the theme. */
data class Palette(
    val id: String,
    val name: String,
    val bg: Int,
    val panel: Int,
    val mine: Int,
    val bot: Int,
    val text: Int,
    val sub: Int,
    val accent: Int,
    val accentHex: String,
    val onAccent: Int,
)

private fun c(v: Long) = v.toInt()

/** Six palettes, each with one warm or cool accent against a quiet ground: a pencil-and-paper feel, not a rainbow of presets. */
object Themes {
    val all = listOf(
        Palette("ink", "Ink", c(0xFF111111), c(0xFF191919), c(0xFF202020), c(0xFF111111), c(0xFFECE7DF), c(0xFF8F8A82), c(0xFFE8743B), "#E8743B", c(0xFF111111)),
        Palette("paper", "Paper", c(0xFFF3EEE4), c(0xFFEAE4D7), c(0xFFE3DCCB), c(0xFFF3EEE4), c(0xFF1C1A17), c(0xFF7A7469), c(0xFFB5441F), "#B5441F", c(0xFFF3EEE4)),
        Palette("moss", "Moss", c(0xFF0F1512), c(0xFF151D18), c(0xFF1B251F), c(0xFF0F1512), c(0xFFE3E8DD), c(0xFF7F8C80), c(0xFFB7D36A), "#B7D36A", c(0xFF0F1512)),
        Palette("dusk", "Dusk", c(0xFF14121C), c(0xFF1B1826), c(0xFF231F32), c(0xFF14121C), c(0xFFE9E4F2), c(0xFF8B84A0), c(0xFFD98CB3), "#D98CB3", c(0xFF14121C)),
        Palette("slate", "Slate", c(0xFF0E1317), c(0xFF141B21), c(0xFF1A232B), c(0xFF0E1317), c(0xFFDCE5EA), c(0xFF7C8D97), c(0xFF5CC2D1), "#5CC2D1", c(0xFF0E1317)),
        Palette("clay", "Clay", c(0xFF1A1411), c(0xFF221A16), c(0xFF2A211C), c(0xFF1A1411), c(0xFFF0E4D8), c(0xFF9A8878), c(0xFFD9A441), "#D9A441", c(0xFF1A1411)),
    )

    fun byId(id: String?): Palette = all.firstOrNull { it.id == id } ?: all[0]
}

/** Colours for the orb itself ("theme" follows the app's colour). */
val ORB_COLOURS = listOf(
    "Follow the theme" to "theme",
    "Ember" to "#E8743B",
    "Amber" to "#D9A441",
    "Moss" to "#B7D36A",
    "Teal" to "#5CC2D1",
    "Orchid" to "#D98CB3",
    "Blue" to "#6C8CFF",
    "Bone" to "#E8ECF8",
)
