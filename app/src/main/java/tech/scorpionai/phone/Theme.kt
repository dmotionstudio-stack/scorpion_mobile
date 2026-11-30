package tech.scorpionai.phone

/**
 * The colours of the app: the same six themes as Scorpion for Windows and Mac (themes.css there), with the same values. [accentHex] is also
 * what the orb is tinted with when it follows the theme; [accentText] is the accent as text on this ground (darker on the light theme).
 */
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
    val accent2: Int,
    val accentHex: String,
    val onAccent: Int,
    val line: Int,
    val accentText: Int,
    val logoWrap: Int,
)

private fun c(v: Long) = v.toInt()

object Themes {
    val all = listOf(
        // Classic: ninja yellow on black
        Palette("classic", "Classic", c(0xFF0E0D0B), c(0xFF161512), c(0xFF2B250F), c(0xFF0E0D0B), c(0xFFF2EEE2), c(0xFFA49E8D), c(0xFFF5C518), c(0xFFD99A00), "#F5C518", c(0xFF141210), c(0xFF302D24), c(0xFFF5C518), c(0xFF0E0D0B)),
        // Hellfire: charred black, fire orange
        Palette("hellfire", "Hellfire", c(0xFF0F0807), c(0xFF170D0B), c(0xFF3A1A10), c(0xFF0F0807), c(0xFFF7ECE6), c(0xFFB39A90), c(0xFFFF6A1A), c(0xFFE8331C), "#FF6A1A", c(0xFF160805), c(0xFF3A1F18), c(0xFFFF6A1A), c(0xFF0F0807)),
        // Blood Moon: near-black wine, crimson
        Palette("bloodmoon", "Blood Moon", c(0xFF0D0709), c(0xFF160B0F), c(0xFF3A1219), c(0xFF0D0709), c(0xFFF5E9EC), c(0xFFB0939B), c(0xFFE0243C), c(0xFF9E1029), "#E0243C", c(0xFFFFFFFF), c(0xFF3A1922), c(0xFFE0243C), c(0xFF0D0709)),
        // Smoke: cool charcoal and steel, amber spark
        Palette("smoke", "Smoke", c(0xFF101214), c(0xFF171A1D), c(0xFF262B30), c(0xFF101214), c(0xFFE8ECEF), c(0xFF959DA5), c(0xFFF0A830), c(0xFFC77A06), "#F0A830", c(0xFF15110A), c(0xFF2F3439), c(0xFFF0A830), c(0xFF101214)),
        // Molten: dark bronze, copper
        Palette("molten", "Molten", c(0xFF100C08), c(0xFF18120C), c(0xFF33230F), c(0xFF100C08), c(0xFFF4ECE2), c(0xFFAE9C86), c(0xFFE08A32), c(0xFFB5541C), "#E08A32", c(0xFF120B05), c(0xFF3B2C1C), c(0xFFE08A32), c(0xFF100C08)),
        // Bone: light sand and ink, gold accent
        Palette("bone", "Bone", c(0xFFF3EEE3), c(0xFFFBF8F1), c(0xFFF1E3B8), c(0xFFF3EEE3), c(0xFF1D1A14), c(0xFF6F675A), c(0xFFD4A20F), c(0xFFA87800), "#D4A20F", c(0xFF1D1A14), c(0xFFD9CFBA), c(0xFF8A6400), c(0xFF2A251B)),
    )

    /** The theme with this id; Classic (the default of the desktop app too) when it is not one of them. */
    fun byId(id: String?): Palette = all.firstOrNull { it.id == id } ?: all[0]

    /**
     * The theme as it should look in this mode: "dark", "light", or "system" (as the phone is set). Bone is the light theme itself; every other
     * theme in light mode gets Bone's sand and ink with its own accent, and Bone in dark mode becomes Classic (the same gold on black).
     */
    fun resolve(id: String?, mode: String?, systemDark: Boolean): Palette {
        val theme = byId(id)
        val dark = when (mode) {
            "light" -> false
            "system" -> systemDark
            else -> true
        }
        if (dark) return if (theme.id == "bone") all[0] else theme
        if (theme.id == "bone") return theme
        val bone = all.first { it.id == "bone" }
        val light = luminance(theme.accent) > 0.5
        return theme.copy(
            bg = bone.bg,
            panel = bone.panel,
            mine = mixColours(bone.bg, theme.accent, 0.2f),
            bot = bone.bot,
            text = bone.text,
            sub = bone.sub,
            onAccent = if (light) c(0xFF1D1A14) else c(0xFFFFFFFF),
            line = bone.line,
            accentText = mixColours(theme.accent2, c(0xFF000000), 0.25f),
            logoWrap = bone.logoWrap,
        )
    }
}

/** Mixes two colours: [t] of [b] in [a]. */
fun mixColours(a: Int, b: Int, t: Float): Int {
    fun ch(shift: Int) = (((a shr shift) and 255) * (1 - t) + ((b shr shift) and 255) * t).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

/** How light a colour looks, from 0 (black) to 1 (white). */
fun luminance(color: Int): Float = (((color shr 16) and 255) * 0.299f + ((color shr 8) and 255) * 0.587f + (color and 255) * 0.114f) / 255f

/** Colours for the orb itself ("theme" follows the app's colour): the accents of the six themes. */
val ORB_COLOURS = listOf(
    "Follow the theme" to "theme",
    "Classic gold" to "#F5C518",
    "Hellfire" to "#FF6A1A",
    "Blood Moon" to "#E0243C",
    "Smoke amber" to "#F0A830",
    "Molten copper" to "#E08A32",
    "Ice" to "#6C8CFF",
    "Bone white" to "#E8ECF8",
)
