package ru.ruscrafting.justteams

import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.command.TabExecutor
import org.bukkit.entity.Player
import ru.arc.observability.StructuredDebugLine

internal data class TeamCommandStatus(
    val ready: Boolean,
    val landSyncs: Int?,
    val landSweep: Boolean?,
    val dungeonTracking: Boolean,
    val minimumMembers: Int,
    val partyBridge: Boolean,
    val gathering: Int,
    val buffEditing: Boolean,
    val identities: Int?,
    val refreshing: Boolean?,
    val refreshFailed: Boolean?,
)

internal class TeamCommand(
    private val version: String,
    private val texts: Texts,
    private val open: (Player) -> Unit,
    private val status: () -> TeamCommandStatus,
) : TabExecutor {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        when (args.firstOrNull()?.lowercase()) {
            "debug" -> if (sender.isLocalConsole() && args.size == 1) {
                val state = status()
                sender.sendMessage(StructuredDebugLine("ARCJUSTTEAMS_DEBUG").line(
                    "version" to version, "ready" to state.ready, "buff_editing" to state.buffEditing,
                    "lands" to (state.landSyncs != null), "land_syncs" to (state.landSyncs ?: "unavailable"),
                    "land_sweep" to (state.landSweep ?: "unavailable"), "party_bridge" to state.partyBridge,
                    "party_preparations" to state.gathering, "dungeon_tracking" to state.dungeonTracking,
                    "min_members" to state.minimumMembers, "nameplate_identities" to (state.identities ?: "unavailable"),
                    "refreshing" to (state.refreshing ?: "unavailable"), "refresh_failed" to (state.refreshFailed ?: "unavailable"),
                ))
            }
            "admin" -> if (sender.canViewAdmin() && args.size == 1) {
                val state = status()
                val player = sender as? Player
                if (!state.ready) sender.sendMessage(texts.get(player, "admin.unavailable"))
                else {
                    sender.sendMessage(when (state.landSyncs) {
                        null -> texts.get(player, "admin.no-lands")
                        0 -> texts.get(player, "admin.lands")
                        else -> texts.get(player, "admin.syncing", mapOf("count" to state.landSyncs))
                    })
                    sender.sendMessage(if (state.dungeonTracking)
                        texts.get(player, "admin.dungeons", mapOf("count" to state.minimumMembers))
                        else texts.get(player, "admin.no-dungeons"))
                }
            }
            else -> if (sender is Player && sender.hasPermission("arcjustteams.use") &&
                args.none { it.equals("debug", ignoreCase = true) }) open(sender)
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String> =
        if (args.size == 1) buildList {
            if (sender.canViewAdmin()) add("admin")
            if (sender.isLocalConsole()) add("debug")
        }.filter { it.startsWith(args[0], ignoreCase = true) } else emptyList()

    private fun CommandSender.isLocalConsole() = this is ConsoleCommandSender && this !is RemoteConsoleCommandSender

    private fun CommandSender.canViewAdmin() = isLocalConsole() ||
        this is Player && isOnline && hasPermission("arcjustteams.admin")
}
