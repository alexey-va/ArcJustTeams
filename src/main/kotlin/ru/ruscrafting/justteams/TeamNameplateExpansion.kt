package ru.ruscrafting.justteams

import me.clip.placeholderapi.expansion.PlaceholderExpansion
import org.bukkit.OfflinePlayer
import org.bukkit.plugin.Plugin
import java.util.UUID

/** TAB and CMI may request off-thread. Read only published online-target snapshots. */
internal class TeamNameplateExpansion(
    private val plugin: Plugin,
    private val ready: (UUID) -> Boolean,
    private val tag: (UUID) -> ClanTagView?,
) : PlaceholderExpansion(), AutoCloseable {
    @Volatile private var closed = false

    override fun getIdentifier(): String = "arcjustteams"
    override fun getAuthor(): String = "RusCrafting"
    override fun getVersion(): String = plugin.pluginMeta.version
    override fun persist(): Boolean = true
    override fun getPlaceholders(): List<String> = listOf(
        "%arcjustteams_nameplate_ready%", "%arcjustteams_tab_suffix%", "%arcjustteams_chat_tag%",
    )

    override fun onRequest(player: OfflinePlayer?, params: String): String = when (params) {
        "tab_suffix", "chat_tag" -> {
            val view = if (closed || player == null) null else tag(player.uniqueId)
            if (params == "chat_tag") view?.chat.orEmpty() else view?.suffix.orEmpty()
        }
        else -> (!closed && params == "nameplate_ready" && player != null && ready(player.uniqueId)).toString()
    }

    override fun close() {
        if (closed) return
        closed = true
        // PAPI's isRegistered uses value equality and can match a newer generation of this expansion.
        if (placeholderAPI.localExpansionManager.findExpansionByIdentifier(identifier).orElse(null) === this) unregister()
    }
}
