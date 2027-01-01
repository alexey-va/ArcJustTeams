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
// TAB adds one space. CMI allows 16 nickname characters (7 px bold), justTeams 6 plain letters.
private const val ROW_WIDTH = BADGE_WIDTH + SPACE_WIDTH + 16 * 7 + MIN_GAP + 6 * 6

internal fun teamTabSuffix(prefix: String, nickname: String, tag: String, color: String): String {
    if (tag.isBlank()) return ""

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
    if (text.isBlank() || text.any { it.isISOControl() || it in "<>%" }) return ""
    val row = Component.empty().append(identity).append(clan)
    val width = DialogTextLayout.naturalWidth(row)
    val gap = if (width == null) MIN_GAP else (ROW_WIDTH - width - badgeCorrection).coerceAtLeast(MIN_GAP)
    val padding = plainText.serialize(DialogTextLayout.spacing.padding(gap))
    return "&r$padding${tabLegacy.serialize(clan)}&r"
}
