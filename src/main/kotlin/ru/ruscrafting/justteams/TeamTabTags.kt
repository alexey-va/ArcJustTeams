package ru.ruscrafting.justteams

import me.clip.placeholderapi.PlaceholderAPI
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.paper.menu.DialogTextLayout
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level

/** Separate from overhead visibility. Only the server thread resolves native and PAPI values. */
internal class TeamTabTags(
    private val plugin: Plugin,
    private val work: BudgetedTaskQueue,
    private val clanFor: (Player) -> TabClan?,
) : Listener {
    private val suffixes = ConcurrentHashMap<UUID, String>()
    private var refresh: CompletableFuture<Unit>? = null
    private var reported = false

    init {
        // Load the bundled font metrics during plugin startup, before the first gameplay refresh.
        DialogTextLayout.naturalWidth(Component.space())
    }

    fun suffix(id: UUID): String = suffixes[id].orEmpty()

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        suffixes.remove(event.player.uniqueId)
    }

    fun refresh() {
        if (refresh?.isDone == false) return
        val players = plugin.server.onlinePlayers.toList().iterator()
        var firstFailure: Exception? = null
        refresh = work.submit({ plugin.isEnabled }) {
            if (!players.hasNext()) return@submit true
            val player = players.next()
            if (player.isOnline) {
                try {
                    val clan = clanFor(player)
                    if (clan == null) suffixes.remove(player.uniqueId)
                    else suffixes[player.uniqueId] = teamTabSuffix(
                        teamRankPrefix(player), tabNickname(player), clan.tag, tabClanColor(clan.id),
                    )
                } catch (failure: Exception) {
                    suffixes.remove(player.uniqueId)
                    if (firstFailure == null) firstFailure = failure
                }
            }
            !players.hasNext()
        }.whenComplete { _, queueFailure ->
            val failure = queueFailure ?: firstFailure
            if (plugin.isEnabled && failure != null && !reported) {
                plugin.logger.log(Level.WARNING, "Could not capture clan tag for TAB. Retrying next pass.", failure)
            }
            reported = failure != null
        }
    }
}

/** Must match TAB's cmi_afk_tab_name condition, including its non-bold AFK nickname. */
internal fun tabNickname(player: Player): String {
    val afk = PlaceholderAPI.setPlaceholders(player, "%cmi_user_afk%") == "§6Да"
    val key = if (afk) "%cmi_user_cleannickname%" else "%cmi_user_nickname%"
    return PlaceholderAPI.setPlaceholders(player, key).takeUnless { it.isBlank() || it == key } ?: player.name
}
