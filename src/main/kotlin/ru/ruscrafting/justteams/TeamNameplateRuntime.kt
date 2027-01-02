package ru.ruscrafting.justteams

import net.kyori.adventure.text.Component
import org.bukkit.Color
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TaskScheduler
import ru.arc.nameplate.NameplateUpsertResult
import ru.arc.nameplate.PlayerNameplateRegistry
import ru.arc.paper.api.ArcNameplateClaim
import ru.arc.paper.nameplate.NativePaperNameplateVisibilityPolicy
import ru.arc.paper.nameplate.PaperNameplateDisplay
import ru.arc.paper.nameplate.PaperNameplateDisplayFactory
import ru.arc.paper.nameplate.PaperNameplateOptions
import ru.arc.paper.nameplate.PaperNameplateViewerContent
import ru.arc.paper.nameplate.PaperNameplateVisibilityPolicy
import ru.arc.paper.nameplate.PaperPlayerNameplates
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import java.util.logging.Level

/** Owns ordinary player plates; event claims suppress the complete ordinary plate for that target. */
internal class TeamNameplateRuntime(
    private val plugin: Plugin,
    private val badge: (UUID) -> Component?,
    texts: Texts,
    scheduler: TaskScheduler,
    private val nativeWork: BudgetedTaskQueue,
    pvpCheck: (Player, Player) -> TeamPvpState,
    identity: (Player) -> TeamNameplateIdentity,
    options: PaperNameplateOptions,
    factory: PaperNameplateDisplayFactory,
    private val closeDisplays: () -> CompletableFuture<Void>,
) : AutoCloseable, Listener {
    private val tasks = LifecycleTaskScope(scheduler)
    // The invisible pixel offsets on a wide graphite badge each use two UTF-16 code units.
    private val registry = PlayerNameplateRegistry(MAX_TARGETS, 3, 256)
    private val rows = TeamNameplateRows(texts, identity)
    private val policy = TeamPvpPolicy(pvpCheck)
    private val displays = TeamNameplateDisplayReadiness(factory)
    private var renderer: PaperPlayerNameplates? = null
    private var refresh: CompletableFuture<Unit>? = null
    private var refreshFailureReported = false
    private var closed = false
    val identityCount: Int get() = displays.readyCount
    val refreshing: Boolean get() = refresh?.isDone == false
    val refreshFailed: Boolean get() = refreshFailureReported
    var cleanup: CompletableFuture<Void> = CompletableFuture.completedFuture(null)
        private set

    init {
        try {
            // One multiline passenger follows the client's player pose without independent teleports.
            renderer = PaperPlayerNameplates.openNearbyViewerScoped(
                plugin, registry, options, scheduler, displays, teamNameplateVisibility(displays, options),
                PaperNameplateViewerContent { viewer, target, common -> rows.forViewer(viewer, common, policy.evaluate(viewer, target)) },
            )
            plugin.server.pluginManager.registerEvents(this, plugin)
            checkNotNull(tasks.runTimer(0L, options.reconcilePeriodTicks, ::refreshRows))
        } catch (failure: Throwable) {
            runCatching(::close).onFailure(failure::addSuppressed)
            cleanup.whenComplete { _, cleanupFailure ->
                if (cleanupFailure != null) plugin.logger.log(Level.WARNING, "Clan nameplate startup cleanup failed", cleanupFailure)
            }
            throw failure
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onQuit(event: PlayerQuitEvent) {
        displays.forget(event.player.uniqueId)
        registry.clearTarget(event.player.uniqueId)
    }

    /** Safe for asynchronous placeholder reads; Bukkit and registry capture stay on the main thread. */
    fun ownsIdentity(playerId: UUID): Boolean = displays.ownsIdentity(playerId)

    private fun refreshRows() {
        if (closed || refresh?.isDone == false) return
        // The registry's existing 512-target bound also bounds the native player snapshot.
        val players = plugin.server.onlinePlayers.take(MAX_TARGETS)
        val ids = players.mapTo(hashSetOf()) { it.uniqueId }
        displays.retainTargets(ids)
        (registry.targetIds() - ids).forEach(registry::clearTarget)
        val pending = players.iterator()
        var firstFailure: Exception? = null
        refresh = nativeWork.submit({ !closed }) {
            if (!pending.hasNext()) return@submit true
            val player = pending.next()
            if (player.isOnline) {
                val failure = displays.capture(plugin, registry, player, ::captureRows)
                if (firstFailure == null) firstFailure = failure
            } else displays.forget(player.uniqueId)
            !pending.hasNext()
        }.whenComplete { _, queueFailure ->
            val failure = queueFailure ?: firstFailure
            if (!closed && failure != null && !refreshFailureReported) {
                refreshFailureReported = true
                plugin.logger.log(Level.WARNING, "Clan nameplate capture failed. Retrying on the next pass.", failure)
            } else if (failure == null) refreshFailureReported = false
        }
    }

    private fun captureRows(player: Player) {
        val current = rows.common(player, badge(player.uniqueId))
        if (current.none { it.key == TeamNameplateRows.RANK }) registry.remove(player.uniqueId, TeamNameplateRows.RANK)
        current.forEach { row ->
            val result = registry.upsert(player.uniqueId, row)
            check(result !is NameplateUpsertResult.Rejected) { "Clan nameplate ${row.key.value} rejected: $result" }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        displays.clear()
        var failure: Throwable? = null
        fun attempt(action: () -> Unit) {
            try { action() } catch (problem: Throwable) {
                if (failure == null) failure = problem else if (problem !== failure) failure.addSuppressed(problem)
            }
        }
        attempt { refresh?.cancel(false) }
        attempt(tasks::close)
        attempt { HandlerList.unregisterAll(this) }
        attempt { renderer?.close() }
        renderer = null
        attempt { registry.clearOwner(TeamNameplateRows.OWNER) }
        attempt {
            try { cleanup = closeDisplays() } catch (problem: Throwable) {
                cleanup = CompletableFuture.failedFuture(problem)
                throw problem
            }
        }
        failure?.let { throw it }
    }

    private companion object {
        const val MAX_TARGETS = 512
    }
}

/** All viewers and TAB use the same main-thread decision for each target. */
internal class TeamNameplateDisplayReadiness(private val delegate: PaperNameplateDisplayFactory) : PaperNameplateDisplayFactory {
    private val capturedTargets = hashMapOf<UUID, NameplateOwner>()
    private val shown = mutableMapOf<UUID, MutableSet<PaperNameplateDisplay>>()
    private val ready = ConcurrentHashMap.newKeySet<UUID>()

    val readyCount: Int get() = ready.size

    /** The only asynchronous entry point; it never inspects Bukkit or mutable renderer state. */
    fun ownsIdentity(playerId: UUID): Boolean = playerId in ready

    fun showsOrdinary(playerId: UUID): Boolean = capturedTargets[playerId] == NameplateOwner.ORDINARY

    /** A malformed prefix must not prevent later players from claiming or returning their plates. */
    fun capture(
        plugin: Plugin,
        registry: PlayerNameplateRegistry,
        player: Player,
        captureRows: (Player) -> Unit,
    ): Exception? {
        val id = player.uniqueId
        return try {
            val owner = nameplateOwner(plugin, id)
            if (owner == NameplateOwner.ORDINARY) captureRows(player)
            captured(id, owner)
            null
        } catch (failure: Exception) {
            registry.clearTarget(id)
            captured(id, NameplateOwner.NATIVE)
            failure
        }
    }

    fun captured(playerId: UUID, owner: NameplateOwner) {
        capturedTargets[playerId] = owner
        publish(playerId)
    }

    fun forget(playerId: UUID) {
        capturedTargets.remove(playerId)
        shown.remove(playerId)
        ready.remove(playerId)
    }

    fun retainTargets(playerIds: Set<UUID>) {
        ((capturedTargets.keys + shown.keys) - playerIds).forEach(::forget)
    }

    fun clear() {
        capturedTargets.clear()
        shown.clear()
        ready.clear()
    }

    override fun create(target: Player, content: Component): PaperNameplateDisplay {
        val display = delegate.create(target, content)
        return object : PaperNameplateDisplay by display {
            override fun show(viewer: Player) {
                guarded { display.show(viewer) }
                shown.getOrPut(targetId) { hashSetOf() }.add(this)
                publish(targetId)
            }

            override fun update(content: Component) = guarded { display.update(content) }

            override fun hide(viewer: Player) = guarded { display.hide(viewer) }

            override fun close() {
                try { display.close() } finally { retired(this) }
            }

            private fun guarded(action: () -> Unit) {
                try { action() } catch (failure: Throwable) {
                    retired(this)
                    throw failure
                }
            }
        }
    }

    private fun retired(display: PaperNameplateDisplay) {
        shown[display.targetId]?.let { handles ->
            handles.remove(display)
            if (handles.isEmpty()) shown.remove(display.targetId)
        }
        publish(display.targetId)
    }

    private fun publish(playerId: UUID) {
        val hasIdentity = when (capturedTargets[playerId]) {
            NameplateOwner.ORIGIN -> true
            NameplateOwner.ORDINARY -> !shown[playerId].isNullOrEmpty()
            NameplateOwner.NATIVE, null -> false
        }
        if (hasIdentity) ready.add(playerId) else ready.remove(playerId)
    }
}

internal fun teamNameplateVisibility(
    displays: TeamNameplateDisplayReadiness,
    options: PaperNameplateOptions,
): PaperNameplateVisibilityPolicy {
    val native = NativePaperNameplateVisibilityPolicy(options)
    return PaperNameplateVisibilityPolicy { viewer, target ->
        displays.showsOrdinary(target.uniqueId) && viewer.vehicle != target && native.canView(viewer, target)
    }
}

internal enum class NameplateOwner { ORDINARY, ORIGIN, NATIVE }

/** Only ArcOrigin claims an already shown replacement. Other modes keep TAB's native fallback. */
internal fun nameplateOwner(plugin: Plugin, targetId: UUID): NameplateOwner {
    var eventsRegistered = false
    var claimed = false
    for (claim in plugin.server.servicesManager.getRegistrations(ArcNameplateClaim::class.java)) {
        val source = claim.plugin.name
        if (source == "ArcEvents") eventsRegistered = true
        if (!claim.provider.owns(targetId)) continue
        if (source == "ArcOrigin") return NameplateOwner.ORIGIN
        claimed = true
    }
    // Keep ordinary plates suppressed through ArcEvents startup and shutdown gaps.
    if (claimed || (!eventsRegistered && plugin.server.pluginManager.isPluginEnabled("ArcEvents"))) return NameplateOwner.NATIVE
    return NameplateOwner.ORDINARY
}

/**
 * Pinned 1.21.11 TextDisplay rows advance 10 font pixels (font height 9 + 1).
 * The whole surface rises from its native passenger origin, 0.3 camera-up above the head.
 * The client keeps that clearance through movement, stance and camera-pitch changes.
 */
internal fun teamNameplateOptions(): PaperNameplateOptions = PaperNameplateOptions(
    reconcilePeriodTicks = 4L,
    maxDistance = 32.0,
    lineWidth = 256,
    viewRange = 0.5F,
    scale = 0.8F,
    verticalOffset = 0.3F,
    shadowed = true,
    backgroundColor = Color.fromARGB(80, 11, 15, 18),
    hideInvisibleTargets = true,
    hideSpectatorTargets = true,
    requireLineOfSight = true,
    brightness = Display.Brightness(15, 15),
)
