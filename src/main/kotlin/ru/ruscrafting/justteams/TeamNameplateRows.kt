package ru.ruscrafting.justteams

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Player
import ru.arc.nameplate.NameplateLayer
import ru.arc.nameplate.NameplateLayerKey
import java.util.regex.Pattern
import kotlin.math.ceil

/** One multiline plate contains rank, clan plus real nickname, and observer-specific health/PvP. */
internal class TeamNameplateRows(private val texts: Texts, private val identity: (Player) -> TeamNameplateIdentity) {
    fun common(target: Player, team: TeamNameplateTeam?): List<NameplateLayer> = buildList {
        val playerIdentity = identity(target)
        val rank = singleLine(playerIdentity.rank)
        if (plainText.serialize(rank).isNotBlank()) add(NameplateLayer(RANK, 400, rank))
        val tag = team?.tag?.filterNot(Char::isISOControl)?.trim()?.take(64).orEmpty()
        val name = if (tag.isEmpty()) playerIdentity.name else Component.empty()
            .append(texts.get(target, "nameplate.clan", mapOf("tag" to tag)))
            .append(Component.space())
            .append(playerIdentity.name)
        add(NameplateLayer(IDENTITY, 200, singleLine(name)))
        val maximum = target.getAttribute(Attribute.MAX_HEALTH)?.value ?: target.health.coerceAtLeast(20.0)
        val absorption = wholeHealth(target.absorptionAmount)
        add(NameplateLayer(HEALTH, 100, singleLine(texts.get(
            target,
            if (absorption > 0) "nameplate.health-absorption" else "nameplate.health",
            mapOf("health" to wholeHealth(target.health), "max_health" to wholeHealth(maximum), "absorption" to absorption),
        ))))
    }

    // Viewers of a target share one immutable snapshot. Never cache the PvP decision or a Player.
    private var lastCommon: Component? = null
    private var lastLocale: String? = null
    private var lastDefault: String? = null
    private val variants = arrayOfNulls<Component>(TeamPvpState.entries.size)

    fun forViewer(viewer: Player, common: Component, pvp: TeamPvpState): Component {
        val locale = texts.clientLocale(viewer)
        val fallback = texts.defaultLocale
        if (lastCommon !== common || lastLocale != locale || lastDefault != fallback) {
            variants.fill(null)
            lastCommon = common
            lastLocale = locale
            lastDefault = fallback
        }
        return variants[pvp.ordinal] ?: common.append(SEPARATOR)
            .append(singleLine(texts.get(viewer, pvp.localeKey)))
            .also { variants[pvp.ordinal] = it }
    }

    companion object {
        const val OWNER = "arcjustteams"
        val RANK = NameplateLayerKey(OWNER, "rank")
        val IDENTITY = NameplateLayerKey(OWNER, "identity")
        val HEALTH = NameplateLayerKey(OWNER, "health")
        private val SEPARATOR = Component.text(" · ", TextColor.color(0xe8dfd2))
        private val plainText = PlainTextComponentSerializer.plainText()
        private val rowControls = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}]")

        private fun singleLine(component: Component): Component = component.replaceText {
            it.match(rowControls).replacement(" ")
        }

        private fun wholeHealth(value: Double): Int =
            if (value.isFinite()) ceil(value.coerceAtLeast(0.0)).toInt() else 0
    }
}
