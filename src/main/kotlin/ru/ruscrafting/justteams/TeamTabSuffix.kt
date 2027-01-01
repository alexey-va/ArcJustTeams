package ru.ruscrafting.justteams

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.paper.menu.DialogTextLayout
import java.util.Random

internal data class TabClan(val id: Int, val tag: String)

// Stable across servers, restarts and renames, including clans created before this addon.
private val palette = listOf(
    "#64E7D2", "#FFB76A", "#91B9FF", "#FFA3D3", "#B6E881", "#C6A0FF",
    "#FFE174", "#72D9FF", "#FF9287", "#A4AEFF", "#F8B5FF", "#79E29C",
)

internal fun tabClanColor(id: Int): String = palette[Random(id * 0x9E3779B9L).nextInt(palette.size)]

private val tabLegacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
private val plainText = PlainTextComponentSerializer.plainText()
private val decorations = Regex("(?i)&[k-o]")

// ItemsAdder rank/role prefixes and the builder icon are all 92×20 at height 10, plus 1 px advance.
private val tabBadge = Regex("[\uE29C\uE5A1-\uE5AC\uE5AF]")
private const val BADGE_WIDTH = 47
private const val SPACE_WIDTH = 4
private const val MIN_GAP = 4
// Reject outliers when choosing a shared edge. Never reserve this width in advance.
internal const val MAX_TAB_EDGE = BADGE_WIDTH + SPACE_WIDTH + 16 * 7 + MIN_GAP + 6 * 6

internal class TeamTabRow(val edge: Int, private val tag: String) {
    fun suffix(commonEdge: Int): String {
        if (tag.isEmpty()) return ""
        val extra = if (edge == 0) 0 else (commonEdge - edge).coerceAtLeast(0)
        val padding = plainText.serialize(DialogTextLayout.spacing.padding(MIN_GAP + extra))
        return "&r$padding$tag&r"
    }
}

internal fun measureTabRow(prefix: String, nickname: String, tag: String, color: String): TeamTabRow {
    // The core font snapshot predates these badges. A single space retains their bold offset.
    var badgeCorrection = 0
    val measuredPrefix = tabBadge.replace(prefix) {
        badgeCorrection += BADGE_WIDTH - SPACE_WIDTH
        " "
    }
    val identity = tabLegacy.deserialize("$measuredPrefix $nickname".replace('§', '&'))
    val clan = tabLegacy.deserialize(tag.replace('§', '&').replace(decorations, ""))
        .colorIfAbsent(TextColor.fromHexString(color))
    val text = plainText.serialize(clan)
    val tagged = text.isNotBlank() && text.none { it.isISOControl() || it in "<>%" }
    val row = if (tagged) Component.empty().append(identity).append(clan) else identity
    // Velocity adds a trailing space before ping only to rows with a tag.
    val edge = DialogTextLayout.naturalWidth(row)?.let {
        it + badgeCorrection + (if (tagged) MIN_GAP else -SPACE_WIDTH)
    }
    return TeamTabRow(edge?.takeIf { it in 1..MAX_TAB_EDGE } ?: 0, if (tagged) tabLegacy.serialize(clan) else "")
}
