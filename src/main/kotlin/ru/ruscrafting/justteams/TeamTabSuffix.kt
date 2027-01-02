package ru.ruscrafting.justteams

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogTextLayout
import java.util.Random

internal data class TabClan(val id: Int, val tag: String, val background: TabBackground = TabBackground.GRAPHITE)

// Stable across servers, restarts and renames, including clans created before this addon.
private val palette = listOf(
    "#64E7D2", "#FFB76A", "#91B9FF", "#FFA3D3", "#B6E881", "#C6A0FF",
    "#FFE174", "#72D9FF", "#FF9287", "#A4AEFF", "#F8B5FF", "#79E29C",
)

internal fun tabClanColor(id: Int): String = palette[Random(id * 0x9E3779B9L).nextInt(palette.size)]

internal val tabLegacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
private val chatLegacy = LegacyComponentSerializer.builder().character('§').hexColors()
    .useUnusualXRepeatedCharacterHexFormat().build()
private val plainText = PlainTextComponentSerializer.plainText()
private val decorations = Regex("(?i)&[k-o]")

// ItemsAdder rank/role prefixes and the builder icon are all 92×20 at height 10, plus 1 px advance.
private val tabBadge = Regex("[\uE29C\uE5A1-\uE5AC\uE5AF]")
private const val BADGE_WIDTH = 47
private const val SPACE_WIDTH = 4
private const val MIN_GAP = 3 * SPACE_WIDTH
// Reject outliers when choosing a shared edge. Never reserve this width in advance.
internal const val MAX_TAB_EDGE = BADGE_WIDTH + SPACE_WIDTH + 16 * 7 + MIN_GAP + MAX_BADGE_INSET + 6 * 6

/** One immutable snapshot for TAB, the inline nameplate and CMI's asynchronous chat formatter. */
internal class ClanTagView(val suffix: String, val badge: Component, val chat: String)

internal class TeamTabRow(val edge: Int, private val tag: String) {
    fun publish(commonEdge: Int): ClanTagView? {
        if (tag.isEmpty()) return null
        val badge = tabLegacy.deserialize(tag)
        // CMI supplies the gap before the tag and restores the channel's message colour after it.
        return ClanTagView(suffix(commonEdge), badge, "§r" + chatLegacy.serialize(badge) + "§r ")
    }

    fun suffix(commonEdge: Int): String {
        if (tag.isEmpty()) return ""
        val extra = if (edge == 0) 0 else (commonEdge - edge).coerceAtLeast(0)
        val padding = plainText.serialize(DialogTextLayout.spacing.padding(MIN_GAP + extra))
        return "&r$padding$tag&r"
    }
}

internal fun measureTabRow(
    prefix: String, nickname: String, tag: String, color: String, background: TabBackground = TabBackground.GRAPHITE,
): TeamTabRow {
    // The core font snapshot predates these badges. A single space retains their bold offset.
    var badgeCorrection = 0
    val measuredPrefix = tabBadge.replace(prefix) {
        badgeCorrection += BADGE_WIDTH - SPACE_WIDTH
        " "
    }
    val identity = tabLegacy.deserialize("$measuredPrefix $nickname".replace('§', '&'))
    val badge = tabBadgeLabel(tag, color, background)
    // Measure the clean text. Overlaid art uses negative advances, which normal text metrics reject.
    // The aligned edge is the end of the letters. TAB adds a space after the right border.
    val edge = DialogTextLayout.naturalWidth(identity)?.let {
        it + badgeCorrection + if (badge == null) -SPACE_WIDTH else MIN_GAP + (badge.textEdge ?: return@let null)
    }
    return TeamTabRow(edge?.takeIf { it in 1..MAX_TAB_EDGE } ?: 0, badge?.legacy.orEmpty())
}

internal data class TabBadgeLabel(val legacy: String, val textEdge: Int?, val inset: Int)

internal fun tabBadgeLabel(tag: String, color: String, style: TabBackground): TabBadgeLabel? {
    if (tag.isBlank()) return null
    val clan = tabLegacy.deserialize(tag.replace('§', '&').replace(decorations, ""))
        .colorIfAbsent(TextColor.fromHexString(color))
    val text = plainText.serialize(clan)
    if (text.isBlank() || text.length > 64 || text.any { it.isISOControl() || it in "<>%{}\u2028\u2029" }) return null
    val width = DialogTextLayout.naturalWidth(clan)
    val plate = width?.let(style::plate)
    if (plate == null) return TabBadgeLabel(tabLegacy.serialize(clan), width, 0)
    return TabBadgeLabel(plate + tabLegacy.serialize(clan) + "&r" + style.trailing, width + style.inset, style.inset)
}
