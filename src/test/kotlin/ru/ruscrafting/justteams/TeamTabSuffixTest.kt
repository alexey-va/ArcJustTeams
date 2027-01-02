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
    fun chatAndNameplateKeepTheSameBadgeWithoutTabAlignmentOrColourBleed() {
        val section = LegacyComponentSerializer.legacySection()
        val plain = PlainTextComponentSerializer.plainText()
        for (style in TabBackground.entries) for (tag in listOf("TST", "§aT§bS§cT", "&#ff5533TST")) {
            val row = measureTabRow("&f\uE5AB", "GrocerMC", tag, "#c6a0ff", style)
            val view = checkNotNull(row.publish(200))
            val label = checkNotNull(tabBadgeLabel(tag, "#c6a0ff", style))
            assertEquals(tabLegacy.deserialize(label.legacy), view.badge)
            assertTrue(view.suffix.endsWith(label.legacy + "&r"))
            assertTrue(view.chat.startsWith("§r") && view.chat.endsWith("§r "))
            val chat = section.deserialize(view.chat.removeSuffix("§r "))
            assertEquals(plain.serialize(view.badge), plain.serialize(chat))
            assertEquals(colors(label.legacy, "TST"), colors(tabLegacy.serialize(chat), "TST"))
            assertEquals("GrocerMC " + plain.serialize(view.badge) + " Привет",
                plain.serialize(section.deserialize("GrocerMC " + view.chat + "Привет")))
            assertTrue('[' !in view.chat && ']' !in view.chat)
            assertEquals(view.chat, row.publish(row.edge)?.chat)
        }
        for (tag in listOf("", " ", "%justteams_colored_tag%", "A\nB", "{name}", "A\u2028B")) {
            assertEquals(null, measureTabRow("", "CrixLab", tag, "#c6a0ff").publish(200))
        }
    }

    @Test
    fun `a lone player has three spaces before the badge`() {
        assertEquals(12, gap("&f\uE5AB&r", "GrocerMC", "TST"))
    }

    @Test
    fun `the four player list fits the widest real row and shrinks on departure`() {
        val prefix = "&f\uE5AB&r"
        val players = listOf("GrocerMC" to "TST", "Atyamova" to "MIR", "AnechkaVishnya" to "MIR", "CrixLab" to "")
        val rows = players.map { (name, tag) -> measureTabRow(prefix, name, tag, color) }
        val edge = rows.maxOf { it.edge }
        assertEquals(160, edge)
        assertEquals(listOf(41, 45, 12), players.take(3).map { (name, tag) -> gap(prefix, name, tag, edge) })
        assertEquals("", rows.last().suffix(edge))
        val smaller = rows.filterIndexed { index, _ -> index != 2 }.maxOf { it.edge }
        assertEquals(131, smaller)
        assertEquals(listOf(12, 16), players.take(2).map { (name, tag) -> gap(prefix, name, tag, smaller) })
        assertEquals(143, measureTabRow(prefix, "W".repeat(16), "", color).edge)
    }

    private fun teamTabSuffix(prefix: String, name: String, tag: String, color: String): String =
        measureTabRow(prefix, name, tag, color).let { it.suffix(it.edge) }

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
            .codePoints().filter { it in 32..126 && it != '|'.code }.toArray()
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
            assertEquals(213, measureTabRow("&f$badge&r", "§l" + "W".repeat(16), "ABCDEF", color).edge)
            assertEquals(12, gap, "U+${badge.code.toString(16)}")
            assertEquals(MAX_TAB_EDGE, measureTabRow("&f$badge&r", "§l" + "W".repeat(16), "ABCDEF", color, TabBackground.CROWN).edge)
        }
    }

    @Test
    fun `narrow letters legacy hex and partial bold use rendered advances`() {
        val prefix = "§f\uE5AB§r"
        for (name in listOf("&lWW&rli", "§lWW§x§a§8§b§0§b§eli", "&#FFFFFF&lWW&#A8B0BEli")) {
            assertEquals(47 + 4 + 2 * 7 + 3 + 2 + 14 + 4 + 2, measureTabRow(prefix, name, "Ii", color).edge)
        }
        assertEquals(4 + 4 * 2 + 14 + 12, measureTabRow("", "iiii", "MW", color).edge)
        assertEquals(2 * 6 + 4 + 4 * 6 + 14 + 5, measureTabRow("&bAB&r", "WWWW", "il", color).edge)
    }

    @Test
    fun `oversized or unmeasured names leave the complete tag with a readable gap`() {
        for (name in listOf("W".repeat(32), "A\u0378")) {
            assertEquals(0, measureTabRow("&f\uE5A1&r", name, "LEGACY", color).edge)
            assertEquals(12, gap("&f\uE5A1&r", name, "LEGACY", 160))
        }
    }

    private val color = "#4C9DDE"

    private fun gap(prefix: String, nickname: String, tag: String, edge: Int? = null): Int {
        val row = measureTabRow(prefix, nickname, tag, color)
        val suffix = row.suffix(edge ?: row.edge)
        val end = "&$color$tag&r${TabBackground.GRAPHITE.trailing}&r"
        assertTrue(suffix.startsWith("&r") && suffix.endsWith(end, ignoreCase = true), suffix)
        val padding = suffix.removePrefix("&r").substringBefore('&')
        return padding.codePoints().toArray().sumOf { point ->
            assertTrue(point in 0xF0F01..0xF0F0A)
            1 shl (point - 0xF0F01)
        }
    }

    @Test
    fun `real glyph advances leave the letters and ping aligned for all eight styles`() {
        for (style in TabBackground.entries) for (tag in listOf("ii", "MiR", "TST", "ABCDEF")) {
            val row = measureTabRow("&f\uE5AB&r", "GrocerMC", tag, color, style)
            val suffix = row.suffix(180)
            val ink = PlainTextComponentSerializer.plainText().serialize(tabLegacy.deserialize(suffix))
            val before = ink.substringBefore(tag)
            val x = before.codePoints().toArray().sumOf { point ->
                when (point) {
                    in 0xF0F01..0xF0F0A -> 1 shl (point - 0xF0F01)
                    in 0xF0F11..0xF0F1A -> -(1 shl (point - 0xF0F11))
                    0xE2F2 -> 3
                    in 0xE5D0..0xE5E1 -> if ((point - 0xE5D0) % 3 == 1) 3 else 8
                    0xE541, 0xE54C -> 10
                    '|'.code -> 2
                    else -> error("unexpected glyph $point")
                }
            }
            assertEquals(180, 99 + x + tag.length * 6 - tag.count { it == 'i' } * 4, "$style $tag")
            assertEquals(style.trailing, ink.substringAfter(tag))
            val sides = before.filter { it.code in 0xE5D0..0xE5E1 }
            if (style == TabBackground.GRAPHITE) assertTrue('\uE2F2' in before)
            else if (style == TabBackground.NONE) assertTrue(sides.isEmpty() && '\uE2F2' !in before)
            else {
                assertEquals(sides.first() + 2, sides.last())
                assertTrue(sides.drop(1).dropLast(1).all { it == sides.first() + 1 })
            }
            assertEquals("", measureTabRow("", "CrixLab", "", color, style).suffix(180))
        }
    }
}
