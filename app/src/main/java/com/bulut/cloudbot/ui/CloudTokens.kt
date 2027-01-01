package com.bulut.cloudbot.ui

enum class ThemeMode(val label: String) {
    SYSTEM("Sistem"), LIGHT("Açık"), DARK("Koyu");
    companion object {
        fun from(value: String?): ThemeMode = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}
enum class CloudKind { PRIMARY, SECONDARY, DANGER }
enum class CloudSize(val height: Int) { SMALL(44), NORMAL(50), LARGE(56) }
enum class CloudTextStyle(val sp: Float, val bold: Boolean, val muted: Boolean) {
    TITLE(24f, true, false), SUBTITLE(18f, true, false), BODY(15f, false, false), CAPTION(13f, false, true)
}
data class CloudPalette(
    val background: Int, val surface: Int, val surfaceAlt: Int, val text: Int,
    val muted: Int, val primary: Int, val onPrimary: Int, val border: Int,
    val danger: Int, val onDanger: Int, val ripple: Int
)

/** All app color and numeric design tokens live here. */
object CloudTokens {
    const val screenPadding = 20
    const val cardPadding = 16
    const val spacing = 12
    const val smallSpacing = 8
    const val radiusCard = 16
    const val radiusButton = 12
    const val radiusChip = 12
    const val stroke = 1
    const val icon = 24
    const val maxContentWidth = 680
    val light = CloudPalette(
        0xFFEFF6FD.toInt(), 0xFFFFFFFF.toInt(), 0xFFE5F0FC.toInt(),
        0xFF12365C.toInt(), 0xFF4A617B.toInt(), 0xFF1764B4.toInt(),
        0xFFFFFFFF.toInt(), 0xFFBDD5ED.toInt(), 0xFFB42332.toInt(),
        0xFFFFFFFF.toInt(), 0x221764B4
    )
    val dark = CloudPalette(
        0xFF0C1625.toInt(), 0xFF142132.toInt(), 0xFF22384F.toInt(),
        0xFFE7F1FB.toInt(), 0xFFB0C6DD.toInt(), 0xFF1764B4.toInt(),
        0xFFFFFFFF.toInt(), 0xFF3F5B76.toInt(), 0xFFB42332.toInt(),
        0xFFFFFFFF.toInt(), 0x4498CEFF
    )
    val learningMark = 0xFFFF4040.toInt()
    const val wheatBubble = 56
    const val wheatPanelWidth = 320
    const val wheatPanelHeight = 390
    val wheat = CloudPalette(
        0xFF11100D.toInt(), 0xFF171510.toInt(), 0xFF282219.toInt(),
        0xFFFFEAC0.toInt(), 0xFFC7B58F.toInt(), 0xFFE7B653.toInt(),
        0xFF201609.toInt(), 0xFF68512B.toInt(), 0xFF9E3535.toInt(),
        0xFFFFFFFF.toInt(), 0x44E7B653
    )
    fun isDark(mode: ThemeMode, systemDark: Boolean): Boolean = when(mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
}
