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
import java.util.logging.Level

/** Resolve native and PAPI values on Paper once, then publish all three presentations together. */
internal class TeamTabTags(
    private val plugin: Plugin,
    private val work: BudgetedTaskQueue,
    private val sharedEdge: (Int) -> Int = { it },
    private val clanFor: (Player) -> TabClan?,
) : Listener {
    @Volatile private var published: Map<UUID, ClanTagView> = emptyMap()
    private val rows = mutableMapOf<UUID, TeamTabRow>()
    private var refresh: CompletableFuture<Unit>? = null
    private var reported = false

    init {
        // Load the bundled font metrics during plugin startup, before the first gameplay refresh.
        DialogTextLayout.naturalWidth(Component.space())
    }

    fun view(id: UUID): ClanTagView? = published[id]

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val id = event.player.uniqueId
        rows.remove(id)
        published = published - id
    }

    fun refresh() {
        if (refresh?.isDone == false) return
        rows.clear()
        val players = plugin.server.onlinePlayers.toList().iterator()
        var firstFailure: Exception? = null
        refresh = work.submit({ plugin.isEnabled }) {
            if (!players.hasNext()) return@submit true
            val player = players.next()
            if (player.isOnline) {
                try {
                    if (player.getMetadata("vanished").any { it.asBoolean() }) return@submit !players.hasNext()
                    val prefix = teamRankPrefix(player)
                    val bot = '\uE5AA' in prefix
                    val clan = if (bot) null else clanFor(player)
                    rows[player.uniqueId] = measureTabRow(
                        prefix, if (bot) player.name else tabNickname(player),
                        clan?.tag.orEmpty(), clan?.let { tabClanColor(it.id) }.orEmpty(),
                        clan?.background ?: TabBackground.NONE,
                    )
                } catch (failure: Exception) {
                    if (firstFailure == null) firstFailure = failure
                }
            }
            !players.hasNext()
        }.whenComplete { _, queueFailure ->
            if (plugin.isEnabled && queueFailure == null) {
                val edge = sharedEdge(rows.values.maxOfOrNull { it.edge } ?: 0)
                published = buildMap {
                    for ((id, row) in rows) row.publish(edge)?.let { put(id, it) }
                }
            }
            val failure = queueFailure ?: firstFailure
            if (plugin.isEnabled && failure != null && !reported) {
                plugin.logger.log(Level.WARNING, "Could not capture clan tag. Retrying next pass.", failure)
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
