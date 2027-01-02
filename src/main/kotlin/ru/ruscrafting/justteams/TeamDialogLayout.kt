package ru.ruscrafting.justteams

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import ru.arc.paper.menu.DialogDecoration
import ru.arc.paper.menu.DialogDecoration.Glyph
import ru.arc.paper.menu.DialogTables
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogBody
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogScreen

internal class TeamDialogLayout private constructor(private val theme: DialogDecoration?) {
    fun notice(text: Component) = PaperDialogBody(text, GRID)

    fun guide(text: Component): PaperDialogBody = if (theme == null) PaperDialogBody(text, WIDTH)
        else DialogTables.filledBody(listOf(listOf(text)), null, WIDTH, listOf(1), DialogTables.PanelSkin.ORNATE)

    fun summary(facts: List<Pair<Component, Component>>, notice: Component? = null): PaperDialogBody {
        if (theme != null && notice == null) return DialogTables.factsBody(facts, DialogTables.FactsLayout.ROWS,
            DialogTables.PanelSpec(DialogTables.PanelSkin.PLUM, WIDTH, 2, false))
        // A separate notice would push the fifth action row below a 320 × 240 viewport.
        val lines = facts.map { (label, value) -> label.append(Component.space()).append(value) }
        val pairs = lines.chunked(2).map { Component.join(JoinConfiguration.separator(Component.text(" · ")), it) }
        return PaperDialogBody(Component.join(JoinConfiguration.newlines(), listOfNotNull(notice) + pairs), WIDTH)
    }

    /** The entire row performs the same action. Keep its outcome visible before the click. */
    fun clanEntry(heading: Component, name: Component, action: Component): Component {
        fun plain() = heading.append(Component.text(" · ")).append(action)
        if (theme == null) return plain()
        val end = DialogTextLayout.naturalWidth(action) ?: return plain()
        for (caption in listOf(heading, name)) {
            val length = DialogTextLayout.naturalWidth(caption) ?: continue
            val gap = GRID - 12 - DialogDecoration.BUTTON_TEXT_X - length - end
            if (gap >= 4) return caption.append(Component.space()).append(DialogTextLayout.spacing.padding(gap - 4)).append(action)
        }
        return plain()
    }

    fun present(screen: PaperDialogScreen, footer: PaperDialogButton): PaperDialogScreen {
        // Keep names whole when a player or settlement supplied a long caption.
        val columns = if (screen.columns == 2 && screen.buttons.any {
            !it.id.value.startsWith("bg_") && (DialogTextLayout.naturalWidth(it.label) ?: 0) > COLUMN - 4 - DialogDecoration.BUTTON_TEXT_X
        }) 1 else screen.columns
        val width = if (columns == 2) COLUMN else GRID
        val grid = screen.buttons.mapTo(ArrayList(screen.buttons.size + 1)) { button ->
            if (button.id.value.startsWith("bg_")) button.copy(width = width)
            else style(button.copy(width = width), icon(button.id.value))
        }
        if (columns == 2 && grid.size % 2 != 0) grid += village()
        return screen.copy(
            title = heading(screen.title), buttons = grid, columns = columns,
            exitButton = if (footer.id.value == "back") style(footer, 0xF9063, BACK) else style(footer, 0xF9060),
        )
    }

    fun backgroundLabel(clan: TabClan, style: TabBackground, caption: Component, selected: Boolean): Component {
        val check = Component.text("✔", NamedTextColor.GREEN)
        val plain = if (selected) check.append(Component.space()).append(caption) else caption
        if (theme == null) return plain
        val sample = tabBadgeLabel(clan.tag, tabClanColor(clan.id), style) ?: return plain
        val width = (sample.textEdge ?: return plain) + sample.inset
        val length = DialogTextLayout.naturalWidth(caption) ?: return plain
        val right = COLUMN - 11 - width
        if (right < 22 + length) return plain
        return theme.buttonLabel(COLUMN) {
            if (selected) at(4, check, DialogTextLayout.glyphWidth('✔'))
            at(17, caption, length)
            at(right, tabLegacy.deserialize(sample.legacy), width)
        }
    }

    private fun heading(title: Component): Component {
        if (theme == null) return title
        val width = DialogTextLayout.naturalWidth(title) ?: return title
        if (width !in 1..240) return title
        val label = if (width <= 96) theme.headingBody(title, width + 152, DialogDecoration.HeadingStyle.DIAMOND).text else title
        // The native header centres the title together with a 10 px gap and the 20 px warning.
        return DialogTextLayout.spacing.padding(30).append(label)
    }

    private fun style(button: PaperDialogButton, icon: Int, frame: DialogDecoration.ButtonFrame? = null): PaperDialogButton {
        if (theme == null) return button
        val caption = if (button.id.value == "back") button.label.replaceText {
            it.match("^‹ ").replacement(Component.empty()).once()
        } else button.label
        val label = theme.iconButtonLabel(caption, button.width, icon, frame) ?: return button
        return button.copy(label = label)
    }

    private fun icon(id: String) = when (id.substringBefore('_')) {
        "create" -> if (id == "create_submit") 0xF9060 else 0x10A012
        "browse", "search" -> 0xF9066
        "members", "member", "request", "demote" -> 0x10A000
        "allies", "ally", "candidate", "public", "join" -> 0x10A012
        "quests", "requests", "incoming", "tag", "background" -> 0x10A018
        "dungeons" -> 0x10A015
        "upgrades", "upgrade", "promote" -> 0x10A001
        "buffs", "buff", "configure" -> 0xE508
        "lands", "land" -> 0x10A003
        "settings" -> 0xF9069
        "spawn", "travel" -> 0x10A011
        "invite", "add", "gather" -> 0xF9062
        "accept", "save", "apply", "send" -> 0xF9060
        "leave", "kick", "disband", "confirm", "unlink", "deny" -> 0xF9071
        "pvp" -> 0xE18B
        "glow" -> 0x10A010
        "description" -> 0x10A006
        "previous" -> 0xF9063
        "next" -> 0xF9064
        "clear" -> 0xF9072
        else -> 0x10A01C
    }

    /** The same 143 px /privat crop and hover masks as ARC's DialogVillageFiller.compact. */
    private fun village(): PaperDialogButton {
        val landscape = theme?.buttonLabel(COLUMN) {
            at(-2, BOTTOM, 87)
            at(55, BOTTOM, 87)
            at(-2, MATTE, 142)
            at(0, MATTE, 142)
            at(-1, Glyph(0xF9091, 142))
        }?.shadowColor(ShadowColor.none()) ?: Component.empty()
        return PaperDialogButton.decoration(PaperDialogActionId.of("fill_end"), landscape, COLUMN)
    }

    companion object {
        private const val COLUMN = 143
        private const val GRID = 2 * COLUMN + 2
        private const val WIDTH = GRID + 10 // panel includes a 10 px inset
        val PACK = TeamDialogLayout(DialogDecoration.library())
        private val PLAIN = TeamDialogLayout(null)

        // The proxy can supply the pack without a status event on this backend.
        fun forStatus(status: Status?): TeamDialogLayout = when (status) {
            null, Status.SUCCESSFULLY_LOADED, Status.ACCEPTED, Status.DOWNLOADED -> PACK
            else -> PLAIN
        }

        private val BACK = DialogDecoration.ButtonFrame(Glyph(0xF9050, 16), Glyph(0xF9051, 17), Glyph(0xF9053, 15))
        private val BOTTOM = Component.text(Character.toString(0xF2003), NamedTextColor.BLACK).font(Key.key("arc:pylon"))
        private val MATTE = Component.text(Character.toString(0xF5015), NamedTextColor.BLACK).font(Key.key("arc:skills"))
    }
}
