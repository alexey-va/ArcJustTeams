package ru.ruscrafting.justteams

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.text.PixelSpacing
import java.util.concurrent.ConcurrentHashMap

internal const val MAX_BADGE_INSET = 7
private val backwards = PixelSpacing(Key.key("minecraft:default"), 0xF0F11)
private val plain = PlainTextComponentSerializer.plainText()
private fun shift(pixels: Int): String = plain.serialize(
    if (pixels < 0) backwards.padding(-pixels) else DialogTextLayout.spacing.padding(pixels),
)

/** Three adjacent default-font glyphs per skin, declared in ItemsAdder arc/configs/clan_tab.yml. */
internal enum class TabBackground(val key: String, private val left: Char? = null) {
    GRAPHITE("graphite"),
    CROWN("crown", '\uE5D0'),
    AURORA("aurora", '\uE5D3'),
    EMBER("ember", '\uE5D6'),
    AMETHYST("amethyst", '\uE5D9'),
    LAUREL("laurel", '\uE5DC'),
    SAKURA("sakura", '\uE5DF'),
    NONE("none");

    val inset = if (left != null) MAX_BADGE_INSET else if (key == "graphite") 2 else 0
    val trailing = shift(inset)
    private val plates = ConcurrentHashMap<Int, String>()

    fun plate(width: Int): String? =
        if (this == NONE || width !in 2..48) null else plates.computeIfAbsent(width, ::draw)

    private fun draw(width: Int): String = buildString {
        var cursor = 0
        fun at(x: Int, glyph: Char, ink: Int) {
            append(shift(x - cursor)).append(glyph)
            cursor = x + ink + 1
        }
        // Overlap the last tile for odd widths. Every column of the middle texture is identical.
        fun tile(start: Int, end: Int, glyph: Char, ink: Int) {
            val last = end - ink
            if (last < start) return
            for (x in start until last step ink) at(x, glyph, ink)
            at(last, glyph, ink)
        }
        val end = inset + width + inset
        if (left != null) {
            append("&f")
            at(0, left, inset)
            tile(inset, inset + width, left + 1, 2)
            at(inset + width, left + 2, inset)
        } else {
            // Graphite uses the neutral 2×9 progress mask, with clipped corners and fine rules.
            append("&#232530")
            tile(1, end - 1, '\uE2F2', 2)
            append("&#767985")
            at(0, '|', 1)
            at(end - 1, '|', 1)
            tile(1, end - 1, '\uE541', 9)
            append("&#232530")
            tile(1, end - 1, '\uE54C', 9)
        }
        append(shift(inset - cursor)).append("&r")
    }

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: GRAPHITE
    }
}
