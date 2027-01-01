package ru.ruscrafting.justteams

import org.bukkit.plugin.Plugin
import ru.arc.core.BoundedAsyncExecutor
import ru.arc.paper.api.ArcRedisService
import ru.arc.paper.redis.PaperRedisClient
import ru.arc.paper.runtime.PaperPluginRuntime
import ru.arc.redis.RedisOperations
import ru.arc.redis.network.ValidatedRedisTopic
import ru.arc.redis.safety.RedisWireCodec
import java.util.UUID

/** Global TAB combines Spawn and Survival. Share only the local maximum, never a padded width. */
internal class TeamTabWidths(
    private val redis: RedisOperations,
    private val now: () -> Long = System::nanoTime,
) : AutoCloseable {
    private val sender = UUID.randomUUID()
    private data class Sample(val edge: Int, val received: Long)
    @Volatile private var peer: Sample? = null
    private val topic = ValidatedRedisTopic.open(
        redis, "arc.clan_tab_width", WidthCodec,
        originAllowed = { it == "spawn" || it == "survival" },
        onMessage = { message, _ ->
            if (message.sender != sender) peer = Sample(message.edge, now())
        },
    )

    fun update(local: Int): Int {
        try {
            topic.publish(Width(sender, local))
        } catch (_: IllegalStateException) {
            return local
        }
        val sample = peer ?: return local
        return if (now() - sample.received < 3_000_000_000L) maxOf(local, sample.edge) else local
    }

    override fun close() {
        try { topic.close() } finally { redis.close() }
    }

    private data class Width(val sender: UUID, val edge: Int)
    private object WidthCodec : RedisWireCodec<Width> {
        override fun encode(value: Width) = "${value.sender}:${value.edge}"
        override fun decode(raw: String): Width {
            require(raw.length in 38..40 && raw[36] == ':')
            val edge = raw.substring(37).toInt()
            require(edge in 0..MAX_TAB_EDGE)
            return Width(UUID.fromString(raw.substring(0, 36)), edge)
        }
    }
}

internal fun sharedTabEdge(plugin: Plugin, worker: BoundedAsyncExecutor, lifecycle: PaperPluginRuntime): (Int) -> Int {
    if (!plugin.server.pluginManager.isPluginEnabled("ARC")) return { it }
    val service = plugin.server.servicesManager.load(ArcRedisService::class.java) ?: return { it }
    val owner = plugin.name
    val logger = plugin.logger
    val connection = worker.submit<TeamTabWidths?> {
        val client = PaperRedisClient.openPrimary(service, owner)
        try {
            TeamTabWidths(client).also {
                client.init()
                logger.info("Shared TAB width subscription registered.")
            }
        } catch (failure: Throwable) {
            client.close()
            throw failure
        }
    }.exceptionally {
        logger.warning("Shared TAB width unavailable. Using local player widths.")
        null
    }
    lifecycle.own(AutoCloseable { connection.thenAccept { it?.close() } })
    return { local -> connection.getNow(null)?.update(local) ?: local }
}
