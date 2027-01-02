package ru.ruscrafting.justteams

import net.luckperms.api.LuckPerms
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.java.JavaPlugin
import ru.arc.config.EmptyConfig
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.PaperArcRuntime
import ru.arc.core.Tasks
import ru.arc.logging.ArcLogging
import ru.arc.logging.LoggingConfigSource
import ru.arc.logging.paper.PaperLoggingPlatform
import ru.arc.observability.RuntimeHealthContribution
import ru.arc.observability.RuntimeHealthState
import ru.arc.paper.display.PaperPacketDisplays
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.nameplate.PacketPaperNameplateDisplayFactory
import ru.arc.paper.runtime.PaperPluginRuntime
import ru.arc.paper.runtime.PaperPluginHotload
import java.util.concurrent.CompletableFuture
import ru.arc.core.BoundedAsyncExecutor
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.BukkitTaskScheduler

open class ArcJustTeamsPlugin : JavaPlugin(), Listener {
    private lateinit var dialogs: TeamDialogs
    private var pluginRuntime: PaperPluginRuntime? = null
    private var storage: BoundedAsyncExecutor? = null
    @Volatile private var nameplates: TeamNameplateRuntime? = null
    private var teamsRuntime: JustTeamsGateway? = null
    @Volatile private var ready = false
    private val hotload = PaperPluginHotload(this, ::stopRuntime)

    override fun onEnable() {
        hotload.beginGeneration()
        hotload.register()
        ready = false
        val lifecycle = PaperPluginRuntime(this, "arc-just-teams", BukkitTaskScheduler(this)).also {
            pluginRuntime = it
            it.start("version" to pluginMeta.version)
        }
        try {
            PaperArcRuntime.installScheduling(this)
            ArcLogging.install(PaperLoggingPlatform("ArcJustTeams", name), LoggingConfigSource { EmptyConfig })
            val worker = BoundedAsyncExecutor("arc-just-teams").also { storage = it }
            saveDefaultConfig()
            reloadConfig()
            val texts = Texts(this)
            val tasks = lifecycle.own(LifecycleTaskScope(BukkitTaskScheduler(this)))
            // Reverse-order close retires nameplate capture before the queue cancels pending work.
            val queue = lifecycle.own(BudgetedTaskQueue(tasks))
            finishEnable(lifecycle, worker, tasks, texts, queue)
        } catch (failure: Throwable) { failStartup(failure) }
    }

    private fun failStartup(failure: Throwable) {
        logger.log(java.util.logging.Level.SEVERE, "Could not prepare ArcJustTeams configuration", failure)
        server.pluginManager.disablePlugin(this)
    }

    internal open fun finishEnable(
        lifecycle: PaperPluginRuntime,
        worker: BoundedAsyncExecutor,
        tasks: LifecycleTaskScope,
        texts: Texts,
        nativeWork: BudgetedTaskQueue,
    ) {
        val teams = lifecycle.own(JustTeamsGateway(nativeWork, worker,
            ru.arc.paper.player.PaperOfflinePlayerData.capture(server))).also { teamsRuntime = it }
        if (server.pluginManager.isPluginEnabled("ArcRanks")) ClanQuestMembershipBridge.install(this, teams)
        val minimum = config.getInt("elite-mobs.minimum-team-members", 2).coerceAtLeast(2)
        val dialogRuntime = lifecycle.own(PaperDialogRuntime(this))
        val lands = if (server.pluginManager.isPluginEnabled("Lands")) LandsBridge(this, nativeWork) else null
        val landReconciler = lands?.let { TeamLandReconciler(teams, it, tasks, logger) }
        val pvpCheck = arcPvpNameplateCheck(this)
        val options = teamNameplateOptions()
        val packets = PaperPacketDisplays(this, "clan-nameplates", nativeWork)
        val tags = TeamTabTags(this, nativeWork, sharedTabEdge(this, worker, lifecycle), teams::tabClan)
        server.pluginManager.registerEvents(tags, this)
        checkNotNull(tasks.runTimer(0L, 20L, tags::refresh))
        nameplates = lifecycle.own(TeamNameplateRuntime(this, { tags.view(it)?.badge }, texts, BukkitTaskScheduler(this), nativeWork,
            pvpCheck, ::teamNameplateIdentity, options,
            PacketPaperNameplateDisplayFactory.attachedIdentity(packets, options), packets::closeAsync))
        lifecycle.own(TeamNameplateExpansion(this,
            ready = { playerId -> ready && nameplates?.ownsIdentity(playerId) == true },
            tag = { playerId -> if (ready) tags.view(playerId) else null },
        )).also {
            check(it.register()) { "PlaceholderAPI rejected ArcJustTeams nameplate expansion registration" }
        }
        lateinit var activeDialogs: TeamDialogs
        val eliteMobsParty = EliteMobsPartyBridge.load()
        val dungeonParties = lifecycle.own(DungeonPartyCoordinator(
            plugin = this,
            teams = teams,
            tasks = tasks,
            eliteMobs = eliteMobsParty,
            logger = logger,
            onArrival = { player, result -> activeDialogs.showDungeonPartyArrival(player, result) },
        ))
        activeDialogs = TeamDialogs(dialogRuntime, texts, teams, lands, landReconciler, tasks, minimum, dungeonParties,
            nativeWork, worker, escapeCloses = { player ->
                server.pluginManager.isPluginEnabled("LuckPerms") &&
                    server.servicesManager.load(LuckPerms::class.java)?.userManager?.getUser(player.uniqueId)
                        ?.cachedData?.metaData?.getMetaValue("arc-menu-escape").equals("close", ignoreCase = true)
            }, layout = { TeamDialogLayout.forStatus(it.resourcePackStatus) })
        dialogs = activeDialogs
        server.pluginManager.registerEvents(this, this)
        landReconciler?.let {
            server.pluginManager.registerEvents(it, this)
            it.start()
        }
        val trackDungeons = config.getBoolean("elite-mobs.enabled", true) && server.pluginManager.isPluginEnabled("EliteMobs")
        if (trackDungeons) server.pluginManager.registerEvents(TeamDungeonTracker(teams, minimum), this)
        val command = TeamCommand(pluginMeta.version, texts, { player -> if (ready) dialogs.begin(player) }) {
            val plugins = server.pluginManager
            val plates = nameplates
            TeamCommandStatus(
                ready = ready && plugins.isPluginEnabled("justTeams"),
                landSyncs = landReconciler?.takeIf { plugins.isPluginEnabled("Lands") }?.pendingCount,
                landSweep = landReconciler?.sweeping,
                dungeonTracking = trackDungeons && plugins.isPluginEnabled("EliteMobs"),
                minimumMembers = minimum,
                partyBridge = eliteMobsParty != null && plugins.isPluginEnabled("EliteMobs"),
                gathering = dungeonParties.gatheringCount,
                buffEditing = teams.buffEditingAvailable(),
                identities = plates?.identityCount,
                refreshing = plates?.refreshing,
                refreshFailed = plates?.refreshFailed,
            )
        }
        requireNotNull(getCommand("clans")).apply { setExecutor(command); tabCompleter = command }
        lifecycle.registerHealth("integrations") {
            RuntimeHealthContribution(
                state = RuntimeHealthState.UP,
                dependencies = mapOf(
                    "justteams" to server.pluginManager.isPluginEnabled("justTeams"),
                    "lands" to server.pluginManager.isPluginEnabled("Lands"),
                    "elitemobs" to server.pluginManager.isPluginEnabled("EliteMobs"),
                ),
            )
        }
        lifecycle.ready("lands" to (lands != null))
        ready = true
        lifecycle.reportHealthEvery(20L * 60L * 5L)
        logger.info("Native team hub enabled; Lands=${server.pluginManager.isPluginEnabled("Lands")}, EliteMobs=${server.pluginManager.isPluginEnabled("EliteMobs")}")
    }

    override fun onDisable() {
        hotload.prepare()
        hotload.close()
    }

    private fun stopRuntime(): Map<String, CompletableFuture<*>> {
        ready = false
        val runtime = pluginRuntime.also { pluginRuntime = null }
        val worker = storage.also { storage = null }
        val plates = nameplates.also { nameplates = null }
        val teams = teamsRuntime.also { teamsRuntime = null }
        var failure: Throwable? = null
        fun attempt(close: () -> Unit) {
            try { close() } catch (error: Throwable) {
                if (failure == null) failure = error else if (failure !== error) failure.addSuppressed(error)
            }
        }
        attempt { runtime?.close() }
        // Accepted justTeams reads/name/model work drains; native continuations are fenced and never awaited by workers.
        attempt { worker?.closeAsync()?.join() }
        failure?.let { logger.log(java.util.logging.Level.SEVERE, "Could not close ArcJustTeams", it) }
        attempt { Tasks.reset() }
        attempt { hotload.retireGameplayRegistrations() }
        attempt { ru.arc.logging.ArcLogging.close() }
        return mapOf("runtime" to (failure?.let { CompletableFuture.failedFuture<Unit>(it) }
            ?: CompletableFuture.completedFuture(Unit)), "nameplates" to
            (plates?.cleanup ?: CompletableFuture.completedFuture<Void>(null)), "buffs" to
            (teams?.cleanup ?: CompletableFuture.completedFuture<Void>(null)))
    }

    // Native commands and other servers can add members without going through our dialogs.
    // Start before justTeams reloads and announces outstanding invitations at login + 40 ticks.
    @EventHandler(priority = EventPriority.LOWEST)
    fun onClanArrival(event: PlayerJoinEvent) {
        if (ready) teamsRuntime?.clearOwnInvite(event.player.uniqueId)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun replaceEmptyTeamCommand(event: PlayerCommandPreprocessEvent) {
        if (!ready) return
        val command = event.message.trim().lowercase()
        val parts = command.split(Regex("\\s+"))
        if (parts.size == 2 && parts[0] in setOf("/team", "/clan", "/guild", "/teams", "/justteams:team") &&
            parts[1] in setOf("quests", "quest")) {
            if (!event.player.hasPermission("arcjustteams.use")) return
            event.isCancelled = true
            dialogs.openQuests(event.player)
            return
        }
        if (!config.getBoolean("replace-empty-team-command", true)) return
        if (command !in setOf("/team", "/clan", "/guild")) return
        if (!event.player.hasPermission("arcjustteams.use")) return
        if (!::dialogs.isInitialized) return
        event.isCancelled = true
        dialogs.begin(event.player)
    }
}
