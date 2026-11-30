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
    val onAccent: Int = 0xFF0B0F1A.toInt(),
)

object Themes {
    val all = listOf(
        Palette("midnight", "Midnight", 0xFF0B0F1A.toInt(), 0xFF151C2E.toInt(), 0xFF2B3A67.toInt(), 0xFF1A2236.toInt(), 0xFFEAF0FF.toInt(), 0xFF9FB0D9.toInt(), 0xFF6C8CFF.toInt(), "#6C8CFF"),
        Palette("amoled", "Amoled black", 0xFF000000.toInt(), 0xFF0E0E0E.toInt(), 0xFF24304F.toInt(), 0xFF141414.toInt(), 0xFFFFFFFF.toInt(), 0xFF9A9A9A.toInt(), 0xFF8AA4FF.toInt(), "#8AA4FF"),
        Palette("ocean", "Ocean", 0xFF061A24.toInt(), 0xFF0C2B3A.toInt(), 0xFF12526B.toInt(), 0xFF0F3547.toInt(), 0xFFE6F7FF.toInt(), 0xFF8CC6DD.toInt(), 0xFF2ED3E6.toInt(), "#2ED3E6"),
        Palette("forest", "Forest", 0xFF0A1710.toInt(), 0xFF11261A.toInt(), 0xFF1F5A3A.toInt(), 0xFF152D20.toInt(), 0xFFE9FFF1.toInt(), 0xFF8FC9A5.toInt(), 0xFF35D08A.toInt(), "#35D08A"),
        Palette("sunset", "Sunset", 0xFF1A0F0C.toInt(), 0xFF2A1812.toInt(), 0xFF7A3B22.toInt(), 0xFF2D1A14.toInt(), 0xFFFFF0E6.toInt(), 0xFFD9A98E.toInt(), 0xFFF0A830.toInt(), "#F0A830"),
        Palette("violet", "Violet", 0xFF120B1E.toInt(), 0xFF1D1330.toInt(), 0xFF4B2E83.toInt(), 0xFF22163A.toInt(), 0xFFF3EBFF.toInt(), 0xFFB9A0E0.toInt(), 0xFFA66CFF.toInt(), "#A66CFF"),
        Palette("rose", "Rose", 0xFF1C0C12.toInt(), 0xFF2B141D.toInt(), 0xFF7A2A42.toInt(), 0xFF2F1822.toInt(), 0xFFFFEEF2.toInt(), 0xFFDDA0B0.toInt(), 0xFFFF5C6C.toInt(), "#FF5C6C"),
        Palette("paper", "Paper (light)", 0xFFF4F6FB.toInt(), 0xFFFFFFFF.toInt(), 0xFFD6E0FF.toInt(), 0xFFE7EBF5.toInt(), 0xFF111827.toInt(), 0xFF5B6478.toInt(), 0xFF3D5AFE.toInt(), "#3D5AFE", 0xFFFFFFFF.toInt()),
    )

    fun byId(id: String?): Palette = all.firstOrNull { it.id == id } ?: all[0]
}

/** Colours for the orb itself ("theme" follows the app's colour). */
val ORB_COLOURS = listOf(
    "Follow the theme" to "theme",
    "Blue" to "#6C8CFF",
    "Amber" to "#F0A830",
    "Green" to "#35D08A",
    "Purple" to "#A66CFF",
    "Red" to "#FF5C6C",
    "Cyan" to "#2ED3E6",
    "White" to "#E8ECF8",
)
