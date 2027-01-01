package ru.ruscrafting.justteams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent

class TeamTabSuffixTest {
    @Test
    fun `automatic colors follow the clan across members and explicit colors win even for white or gradients`() {
        val first = tabClanColor(7)
        val palette = (1..128).map(::tabClanColor).toSet()
        assertEquals(12, palette.size)
        assertEquals(first, tabClanColor(7))
        val automatic = TextColor.fromHexString(first)
        for (nickname in listOf("GrocerMC", "Atyamova", "AnechkaVishnya")) {
            assertEquals(List(3) { automatic }, colors(teamTabSuffix("", nickname, "MIR", first), "MIR"))
        }
        fun styled(tag: String) = colors(teamTabSuffix("", "Player", tag, first), "TST")
        assertEquals(List(3) { NamedTextColor.WHITE }, styled("§fTST"))
        assertEquals(List(3) { NamedTextColor.GREEN }, styled("&aTST"))
        assertEquals(listOf(TextColor.color(0x12abed), TextColor.color(0xff0123), NamedTextColor.RED),
            styled("§x§1§2§a§b§e§dT§#ff0123S§cT"))
        assertEquals("", teamTabSuffix("", "Player", "%justteams_colored_tag%", first))
        assertEquals("", teamTabSuffix("", "Player", "A\nB", first))
    }

    private fun colors(suffix: String, expected: String): List<TextColor?> {
        val decoded = LegacyComponentSerializer.legacyAmpersand().deserialize(suffix)
        val visible = PlainTextComponentSerializer.plainText().serialize(decoded)
            .codePoints().filter { it !in 0xF0F01..0xF0F0A }.toArray()
        assertEquals(expected, String(visible, 0, visible.size))
        val colors = mutableListOf<TextColor?>()
        fun visit(node: Component, inherited: TextColor?) {
            val color = node.color() ?: inherited
            if (node is TextComponent) node.content().filter(Char::isLetter).forEach { colors += color }
            node.children().forEach { visit(it, color) }
        }
        visit(decoded, null)
        return colors
    }

    @Test
    fun `no clan leaves neither padding nor style codes`() {
        for (tag in listOf("", "   ")) assertEquals("", teamTabSuffix("&f\uE5A1&r", "Player", tag, color))
    }

    @Test
    fun `all rank badges leave one common edge even for a full bold nickname and six letters`() {
        val badges = ('\uE5A1'..'\uE5A9') + listOf('\uE5AB', '\uE5AC', '\uE5AF', '\uE29C')
        for (badge in badges) {
            val gap = gap("&f$badge&r", "§l" + "W".repeat(16), "ABCDEF")
            assertEquals(4, gap, "U+${badge.code.toString(16)}")
            assertEquals(203, 47 + 4 + 16 * 7 + gap + 6 * 6)
        }
    }

    @Test
    fun `narrow letters legacy hex and partial bold use rendered advances`() {
        val prefix = "§f\uE5AB§r"
        for (name in listOf("&lWW&rli", "§lWW§x§a§8§b§0§b§eli", "&#FFFFFF&lWW&#A8B0BEli")) {
            assertEquals(203, 47 + 4 + 2 * 7 + 3 + 2 + gap(prefix, name, "Ii") + 4 + 2)
        }
        assertEquals(203, 4 + 4 * 2 + gap("", "iiii", "MW") + 12)
        assertEquals(203, 2 * 6 + 4 + 4 * 6 + gap("&bAB&r", "WWWW", "il") + 5)
    }

    @Test
    fun `oversized or unmeasured names leave the complete tag with a readable gap`() {
        assertEquals(4, gap("&f\uE5A1&r", "W".repeat(32), "LEGACY"))
        assertEquals(4, gap("&f\uE5A1&r", "A\u0378", "LEGACY"))
    }

    private val color = "#4C9DDE"

    private fun gap(prefix: String, nickname: String, tag: String): Int {
        val suffix = teamTabSuffix(prefix, nickname, tag, color)
        val end = "&$color$tag&r"
        assertTrue(suffix.startsWith("&r") && suffix.endsWith(end, ignoreCase = true), suffix)
        val padding = suffix.removePrefix("&r").dropLast(end.length)
        return padding.codePoints().toArray().sumOf { point ->
            assertTrue(point in 0xF0F01..0xF0F0A)
            1 shl (point - 0xF0F01)
        }
    }
}
