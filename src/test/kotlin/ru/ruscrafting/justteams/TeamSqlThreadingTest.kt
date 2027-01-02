package ru.ruscrafting.justteams

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import me.angeschossen.lands.api.LandsIntegration
import me.angeschossen.lands.api.applicationframework.util.ULID
import me.angeschossen.lands.api.land.Land
import me.clip.placeholderapi.PlaceholderAPI
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.OfflinePlayer
import org.bukkit.Server
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.PluginManager
import org.bukkit.plugin.java.JavaPlugin
import org.junit.jupiter.api.io.TempDir
import ru.arc.core.BoundedAsyncExecutor
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.player.PaperOfflinePlayerData
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Logger
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TeamSqlThreadingTest {
    @Test
    fun `TAB shares one async read per visible clan and confirms edits only after native readback`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ClanBackground")
            val actor = paper.addPlayer("Leader")
            val peer = paper.addPlayer("Peer")
            val permissions = actor.addAttachment(plugin)
            permissions.setPermission("arcjustteams.use", true)
            val team = SqlNativeTeam(linkedSetOf(actor.uniqueId, peer.uniqueId))
            val manager = SqlNativeTeamManager(team)
            val nativePlugin = mockk<SqlNativePlugin> {
                every { getTeamManager() } returns manager
                every { getConfigManager() } returns manager
                every { getTeamUpgradeManager() } returns Any()
                every { getTeamBuffManager() } returns null
            }
            val pluginManager = mockk<PluginManager> { every { getPlugin("justTeams") } returns nativePlugin }
            val first = SqlReadGate()
            val readback = SqlReadGate()
            mockkStatic(Bukkit::class, PlaceholderAPI::class)
            try {
                every { Bukkit.getPluginManager() } returns pluginManager
                val tag = "%justteams_colored_tag%"
                every { PlaceholderAPI.setPlaceholders(actor, tag) } returns ""
                every { PlaceholderAPI.setPlaceholders(peer, tag) } returns "§aT"
                LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                    BudgetedTaskQueue(tasks).use { work ->
                        BoundedAsyncExecutor("tab-clan").use { worker ->
                            val teams = JustTeamsGateway(work, worker, mockk()) { _, _ -> null }
                            val key = JustTeamsGateway.TAB_BACKGROUND
                            team.custom[key] = "aurora"
                            assertEquals(null, teams.tabClan(actor))
                            assertEquals(TabBackground.GRAPHITE, teams.tabBackground(7))
                            assertEquals(0, team.tabReads.get())
                            team.delay.set(first)
                            assertEquals(TabBackground.GRAPHITE, teams.tabClan(peer)?.background)
                            assertTrue(first.entered.await(5, TimeUnit.SECONDS))
                            val menu = teams.loadTabBackground(actor, 7)
                            every { PlaceholderAPI.setPlaceholders(actor, tag) } returns "§aT"
                            repeat(5) { teams.tabClan(actor); teams.tabClan(peer) }
                            assertFalse(menu.isDone)
                            first.release.countDown()
                            assertEquals(TabBackground.AURORA, menu.get(5, TimeUnit.SECONDS))
                            assertEquals(TabClan(7, "§aT", TabBackground.AURORA), teams.tabClan(actor))
                            assertEquals(1, team.tabReads.get())

                            fun save(id: Int = 7) = teams.setTabBackground(actor, id, TabBackground.EMBER)
                            assertFalse(save(8).join())
                            team.elevated = false
                            assertFalse(teams.canSetTabBackground(actor, 7))
                            assertFalse(save().join())
                            team.elevated = true
                            manager.tagsEnabled = false
                            assertFalse(save().join())
                            manager.tagsEnabled = true
                            permissions.setPermission("arcjustteams.use", false)
                            assertFalse(save().join())
                            permissions.setPermission("arcjustteams.use", true)
                            team.memberIds.remove(actor.uniqueId)
                            assertFalse(save().join())
                            team.memberIds.add(actor.uniqueId)
                            assertEquals("aurora", team.custom[key])
                            assertTrue(teams.canSetTabBackground(actor, 7))

                            var ticks = 0
                            tasks.runTimer(1, 1) { ticks++ }
                            team.delay.set(readback)
                            val saved = save()
                            assertTrue(readback.entered.await(5, TimeUnit.SECONDS))
                            paper.performTicks(5)
                            assertEquals(5, ticks)
                            assertFalse(saved.isDone)
                            assertFalse(save().join())
                            assertEquals(TabBackground.AURORA, teams.tabClan(peer)?.background)
                            readback.release.countDown()
                            assertTrue(saved.get(5, TimeUnit.SECONDS))
                            assertEquals("ember", team.custom[key])
                            assertEquals(TabBackground.EMBER, teams.tabClan(peer)?.background)
                            assertEquals(2, team.tabReads.get())
                            team.acknowledgeOnly = true
                            assertFalse(teams.setTabBackground(actor, 7, TabBackground.GRAPHITE).get(5, TimeUnit.SECONDS))
                            assertEquals(TabBackground.EMBER, teams.tabBackground(7))
                            team.custom[key] = "none" // A change made on the other server.
                            assertEquals(TabBackground.NONE, teams.loadTabBackground(actor, 7).get(5, TimeUnit.SECONDS))
                            assertEquals(TabBackground.NONE, teams.tabClan(peer)?.background)
                        }
                    }
                }
            } finally {
                first.release.countDown()
                readback.release.countDown()
                unmockkStatic(Bukkit::class, PlaceholderAPI::class)
            }
        }
    }

    @Test
    fun `TAB refreshes an active clan after ten seconds and a late read cannot replace a save`() {
        var now = 0L
        BoundedAsyncExecutor("tab-expiry", threads = 2).use { worker ->
            val backgrounds = TeamTabBackgrounds(worker, Logger.getAnonymousLogger()) { now }
            assertEquals(TabBackground.GRAPHITE, backgrounds.reload(7) { TabBackground.GRAPHITE }.get(5, TimeUnit.SECONDS))
            val reads = AtomicInteger()
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            fun capture() = backgrounds.capture(7) {
                reads.incrementAndGet()
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                TabBackground.LAUREL
            }
            try {
                repeat(9) { now += 1_000_000_000L; capture() }
                assertEquals(0, reads.get())
                now += 1_000_000_000L
                assertEquals(TabBackground.GRAPHITE, capture())
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                val oldRead = backgrounds.reload(7) { error("Expected to reuse in-flight read") }
                assertTrue(backgrounds.save(7) { TabBackground.EMBER }.get(5, TimeUnit.SECONDS))
                release.countDown()
                oldRead.get(5, TimeUnit.SECONDS)
                assertEquals(TabBackground.EMBER, capture())
                assertEquals(1, reads.get())
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    fun `join rechecks the native target mode capacity and rights before dispatch and reads only its requests`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ClanJoin")
            val player = paper.addPlayer("Guest")
            val permissions = player.addAttachment(plugin)
            permissions.setPermission("arcjustteams.use", true)
            permissions.setPermission("justteams.command.join", true)
            val team = SqlNativeTeam(linkedSetOf(UUID.randomUUID()))
            val manager = SqlNativeTeamManager(team)
            val nativePlugin = mockk<SqlNativePlugin> {
                every { getTeamManager() } returns manager
                every { getConfigManager() } returns manager
                every { getTeamUpgradeManager() } returns Any()
                every { getTeamBuffManager() } returns null
            }
            val pluginManager = mockk<PluginManager> { every { getPlugin("justTeams") } returns nativePlugin }
            mockkStatic(Bukkit::class)
            try {
                every { Bukkit.getPluginManager() } returns pluginManager
                LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                    BudgetedTaskQueue(tasks).use { work ->
                        BoundedAsyncExecutor("join-test").use { worker ->
                            val teams = JustTeamsGateway(work, worker, mockk()) { _, _ -> null }
                            val open = TeamBrowseSnapshot("Team", "T", 1, true, id = 7)
                            val closed = open.copy(public = false)
                            assertTrue(teams.prepareJoinAsync(open.name).get(5, TimeUnit.SECONDS))
                            assertFalse(teams.prepareJoinAsync("Missing").get(5, TimeUnit.SECONDS))
                            assertFalse(teams.tryJoin(player, open.copy(id = 8)))
                            assertFalse(teams.tryJoin(player, open.copy(name = "Renamed")))
                            assertFalse(teams.tryJoin(player, open.copy(tag = "OLD")))
                            assertFalse(teams.tryJoin(player, closed))
                            team.open = false
                            assertFalse(teams.tryJoin(player, open))
                            team.memberIds += UUID.randomUUID()
                            assertFalse(teams.tryJoin(player, closed))
                            team.memberIds.remove(team.memberIds.last())
                            team.memberIds += player.uniqueId
                            assertFalse(teams.tryJoin(player, closed))
                            team.memberIds.remove(player.uniqueId)
                            for (permission in listOf("arcjustteams.use", "justteams.command.join")) {
                                permissions.setPermission(permission, false)
                                assertFalse(teams.tryJoin(player, closed))
                                permissions.setPermission(permission, true)
                            }
                            assertTrue(manager.joins.isEmpty())
                            assertTrue(teams.tryJoin(player, closed))
                            assertFalse(teams.hasJoinRequest(player.uniqueId, closed))
                            team.joinRequests += player.uniqueId
                            assertTrue(teams.hasJoinRequest(player.uniqueId, closed))
                            assertFalse(teams.hasJoinRequest(player.uniqueId, closed.copy(id = 8)))
                            assertFalse(teams.tryJoin(player, closed))
                            team.open = true
                            assertFalse(teams.hasJoinRequest(player.uniqueId, open))
                            assertTrue(teams.tryJoin(player, open))
                            assertEquals(listOf("Team", "Team"), manager.joins)
                        }
                    }
                }
            } finally {
                unmockkStatic(Bukkit::class)
            }
        }
    }

    @Test
    fun `roster resolves uncached names from level player data after migration`(@TempDir level: Path) {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("OfflineRoster")
            val online = paper.addPlayer("OnlineMember")
            val migrated = UUID.randomUUID()
            val missing = UUID.fromString("ffff0000-0000-0000-0000-000000000001")
            val team = SqlNativeTeam(linkedSetOf(missing, migrated, online.uniqueId))
            val nativePlugin = mockk<SqlNativePlugin> {
                every { getTeamManager() } returns SqlNativeTeamManager(team)
                every { getTeamUpgradeManager() } returns Any()
                every { getTeamBuffManager() } returns null
            }
            val pluginManager = mockk<PluginManager> { every { getPlugin("justTeams") } returns nativePlugin }
            val server = mockk<Server>(moreInterfaces = arrayOf(TeamLevelDirectory::class))
            every { server.isPrimaryThread } returns true
            every { (server as TeamLevelDirectory).getLevelDirectory() } returns level
            // MockBukkit creates a random name for an unknown UUID. Paper can return a cache miss.
            val unknown = mockk<OfflinePlayer> {
                every { playerProfile } returns mockk { every { name } returns null }
            }
            val current = Files.createDirectories(level.resolve("players/data"))
            val legacy = Files.createDirectories(level.resolve("playerdata"))
            writePlayerName(current, migrated, "ArchivedMember")
            writePlayerName(current, online.uniqueId, "StaleOnlineName")
            writePlayerName(legacy, migrated, "StaleLegacyName")
            writePlayerName(legacy, missing, "LegacyOnlyName")

            mockkStatic(Bukkit::class)
            try {
                every { Bukkit.getPluginManager() } returns pluginManager
                every { Bukkit.getOfflinePlayer(migrated) } returns unknown
                every { Bukkit.getOfflinePlayer(missing) } returns unknown
                LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                    BudgetedTaskQueue(tasks).use { work ->
                        BoundedAsyncExecutor("offline-roster-test").use { worker ->
                            val teams = JustTeamsGateway(work, worker, PaperOfflinePlayerData.capture(server))
                            val roster = teams.membersAsync(team)
                            paper.until { roster.isDone }
                            assertEquals(listOf(
                                TeamMemberSnapshot(online.uniqueId, "OnlineMember", "member", true),
                                TeamMemberSnapshot(migrated, "ArchivedMember", "member", false),
                                TeamMemberSnapshot(missing, "ffff0000", "member", false),
                            ), roster.join())
                        }
                    }
                }
            } finally {
                unmockkStatic(Bukkit::class)
            }
        }
    }

    @Test
    fun `delayed SQL leaves ticks free and trust waits revalidates retries and closes safely`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("TeamSqlTest")
            val player = paper.addPlayer("Member")
            val departed = UUID.randomUUID()
            val retained = player.uniqueId
            val nativeTeam = SqlNativeTeam(linkedSetOf(departed, retained))
            val manager = SqlNativeTeamManager(nativeTeam)
            val nativePlugin = mockk<SqlNativePlugin> {
                every { getTeamManager() } returns manager
                every { getTeamUpgradeManager() } returns Any()
                every { getQuestManager() } returns null
                every { getTeamBuffManager() } returns null
            }
            val pluginManager = mockk<PluginManager> { every { getPlugin("justTeams") } returns nativePlugin }
            val integration = mockk<LandsIntegration>()
            val identifier = mockk<ULID>()
            val land = mockk<Land>()
            val trusted = mutableSetOf<UUID>()
            mockkStatic(Bukkit::class)
            mockkStatic(LandsIntegration::class)
            mockkStatic(ULID::class)
            every { Bukkit.getPluginManager() } returns pluginManager
            every { LandsIntegration.of(plugin) } returns integration
            every { ULID.fromString("settlement") } returns identifier
            every { integration.getLandByULID(identifier) } answers { assertTrue(Bukkit.isPrimaryThread()); land }
            every { land.exists() } answers { assertTrue(Bukkit.isPrimaryThread()); true }
            every { land.ownerUID } returns UUID.randomUUID()
            every { land.isTrusted(any<UUID>()) } answers { firstArg<UUID>() in trusted }
            every { land.trustPlayer(any<UUID>()) } answers {
                assertTrue(Bukkit.isPrimaryThread())
                trusted.add(firstArg())
            }
            val tasks = LifecycleTaskScope(BukkitTaskScheduler(plugin))
            val work = BudgetedTaskQueue(tasks, maximumSteps = 2)
            val worker = BoundedAsyncExecutor("team-sql-test", capacity = 1)
            val gates = mutableListOf<SqlReadGate>()
            fun gate() = SqlReadGate().also(gates::add)
            try {
                val gateway = JustTeamsGateway(work, worker, mockk())
                val clan = checkNotNull(gateway.clanMembership(retained))
                assertEquals("justteams:7", clan.clanId())
                assertEquals(setOf(departed, retained), clan.memberIds())
                nativeTeam.memberIds.remove(departed)
                assertEquals(setOf(departed, retained), clan.memberIds(), "Accepted snapshot must remain immutable")
                assertEquals(null, gateway.clanMembership(departed))
                nativeTeam.memberIds.add(departed)
                val reconciler = TeamLandReconciler(gateway, LandsBridge(plugin, work), tasks, plugin.logger)
                val snapshot = sqlTeamSnapshot(nativeTeam, retained)
                var heartbeats = 0
                tasks.runTimer(1, 1) { heartbeats++ }
                val enumeration = gate().also { manager.delay.set(it) }
                val membership = gate().also { nativeTeam.delay.set(it) }
                reconciler.start()
                paper.performTicks(100)
                assertTrue(enumeration.entered.await(5, TimeUnit.SECONDS))
                val before = heartbeats
                paper.performTicks(5)
                assertEquals(before + 5, heartbeats)
                assertTrue(trusted.isEmpty())
                enumeration.release.countDown()
                paper.until { membership.entered.count == 0L }
                val result = reconciler.reconcile(snapshot)
                assertSame(result, reconciler.reconcile(snapshot))
                assertFalse(result.isDone)
                val authorization = gate().also { nativeTeam.delay.set(it) }
                membership.release.countDown()
                paper.until { authorization.entered.count == 0L }
                assertFalse(result.isDone)
                assertTrue(trusted.isEmpty())
                nativeTeam.memberIds.remove(departed)
                authorization.release.countDown()
                paper.until { result.isDone }
                assertEquals(LandSyncResult(1, 0), result.join())
                assertEquals(setOf(retained), trusted)

                // Both other enumeration callers also dispatch the blocking public API.
                val browse = gateway.browseTeamsAsync()
                paper.until { browse.isDone }
                assertEquals("Team", browse.join().single().name)
                val elsewhere = gateway.landLinkedElsewhere(99, "settlement")
                paper.until { elsewhere.isDone }
                assertTrue(elsewhere.join())

                // The join path must use the cache-only team lookup, not a full SQL-backed snapshot.
                val joined = gate().also { nativeTeam.delay.set(it) }
                reconciler.onJoin(PlayerJoinEvent(player, Component.empty()))
                paper.performTicks(40)
                paper.until { joined.entered.count == 0L }
                val onJoin = reconciler.reconcile(snapshot)
                joined.release.countDown()
                paper.until { onJoin.isDone }
                assertEquals(LandSyncResult(0, 0), onJoin.join())
                paper.performTicks(2)

                // Worker admission failure is visible and releases the team's retry guard.
                val occupied = gate()
                worker.submit { occupied.pause() }
                assertTrue(occupied.entered.await(5, TimeUnit.SECONDS))
                val queued = worker.submit { Unit }
                val rejected = reconciler.reconcile(snapshot)
                paper.until { rejected.isDone }
                assertTrue(rejected.isCompletedExceptionally)
                occupied.release.countDown()
                paper.until { queued.isDone }
                paper.performTicks(2)
                val retry = reconciler.reconcile(snapshot)
                paper.until { retry.isDone }
                assertEquals(LandSyncResult(0, 0), retry.join())
                paper.performTicks(2)

                val nextEnumeration = gate().also { manager.delay.set(it) }
                val nextMembership = gate().also { nativeTeam.delay.set(it) }
                paper.performTicks(1_200)
                assertTrue(nextEnumeration.entered.await(5, TimeUnit.SECONDS))
                nextEnumeration.release.countDown()
                paper.until { nextMembership.entered.count == 0L }
                val nextSweep = reconciler.reconcile(snapshot)
                nextMembership.release.countDown()
                paper.until { nextSweep.isDone }
                assertEquals(LandSyncResult(0, 0), nextSweep.join())
                paper.performTicks(2)

                // A local unlink invalidates even an already-read link waiting to return from I/O.
                nativeTeam.memberIds.add(departed)
                val unlinkRead = gate().also { nativeTeam.delay.set(it) }
                val unlinked = reconciler.reconcile(snapshot)
                paper.until { unlinkRead.entered.count == 0L }
                nativeTeam.dialogIo = true // Existing dialog write is deliberately outside this bounded fix.
                try { assertTrue(gateway.unbindLand(nativeTeam, "settlement")) }
                finally { nativeTeam.dialogIo = false }
                unlinkRead.release.countDown()
                paper.until { unlinked.isDone }
                assertEquals(LandSyncResult(0, 0), unlinked.join())
                assertEquals(setOf(retained), trusted)
                paper.performTicks(2)

                nativeTeam.custom[JustTeamsGateway.LAND_IDS] = "settlement"
                val closingRead = gate().also { nativeTeam.delay.set(it) }
                val closing = reconciler.reconcile(snapshot)
                paper.until { closingRead.entered.count == 0L }
                work.close()
                tasks.close()
                closingRead.release.countDown()
                paper.until { closing.isDone }
                assertTrue(closing.isCompletedExceptionally)
                assertEquals(setOf(retained), trusted)
            } finally {
                gates.forEach { it.release.countDown() }
                work.close()
                tasks.close()
                worker.closeAsync().get(5, TimeUnit.SECONDS)
                unmockkStatic(Bukkit::class)
                unmockkStatic(LandsIntegration::class)
                unmockkStatic(ULID::class)
            }
        }
    }
}

private fun MockBukkitTestRuntime.until(done: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (!done() && System.nanoTime() < deadline) {
        performTicks(1)
        Thread.sleep(1)
    }
    assertTrue(done(), "Async stage did not reach terminal completion")
}

class SqlReadGate {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    fun pause() {
        assertFalse(Bukkit.isPrimaryThread(), "SQL ran on Paper's owning thread")
        entered.countDown()
        assertTrue(release.await(5, TimeUnit.SECONDS), "Test did not release SQL")
    }
}

open class SqlNativePlugin : JavaPlugin() {
    open fun getTeamManager(): Any = error("Test stub")
    open fun getConfigManager(): Any = error("Test stub")
    open fun getTeamUpgradeManager(): Any = error("Test stub")
    open fun getQuestManager(): Any? = null
    open fun getTeamBuffManager(): Any? = null
}

class SqlNativeTeamManager(private val team: SqlNativeTeam) {
    var tagsEnabled = true
    fun isTeamTagEnabled(): Boolean { assertTrue(Bukkit.isPrimaryThread()); return tagsEnabled }
    val joins = mutableListOf<String>()
    fun getTeamByName(name: String): SqlNativeTeam? {
        assertFalse(Bukkit.isPrimaryThread())
        return team.takeIf { name == "Team" }
    }
    fun getTeamNameCache() = mapOf("team" to team)
    fun getMaxTeamSize(target: SqlNativeTeam): Int { assertSame(team, target); return 2 }
    fun joinTeam(player: Player, name: String) {
        assertTrue(Bukkit.isPrimaryThread())
        assertTrue(player.isOnline)
        joins += name
    }
    val delay = AtomicReference<SqlReadGate?>()
    fun getAllTeams(): List<SqlNativeTeam> {
        assertFalse(Bukkit.isPrimaryThread())
        delay.getAndSet(null)?.pause()
        return listOf(team)
    }
    fun getPlayerTeamCached(id: UUID): SqlNativeTeam? {
        assertTrue(Bukkit.isPrimaryThread())
        return team.takeIf { id in it.memberIds }
    }
}

class SqlNativeTeam(val memberIds: MutableSet<UUID>) {
    var elevated = true
    var acknowledgeOnly = false
    val tabReads = AtomicInteger()
    fun hasElevatedPermissions(id: UUID): Boolean { assertTrue(Bukkit.isPrimaryThread()); return elevated && isMember(id) }
    var open = true
    val joinRequests = mutableListOf<UUID>()
    val delay = AtomicReference<SqlReadGate?>()
    val custom = ConcurrentHashMap(mapOf(JustTeamsGateway.LAND_IDS to "settlement"))
    @Volatile var dialogIo = false
    fun getId() = 7
    fun getPlainName(): String { assertTrue(Bukkit.isPrimaryThread()); return "Team" }
    fun getPlainTag(): String { assertTrue(Bukkit.isPrimaryThread()); return "T" }
    fun isPublic(): Boolean { assertTrue(Bukkit.isPrimaryThread()); return open }
    fun isMember(id: UUID): Boolean = id in memberIds
    fun getPoints(): Long { assertTrue(Bukkit.isPrimaryThread()); return 0L }
    fun getTier(): Int { assertTrue(Bukkit.isPrimaryThread()); return 1 }
    fun acceptsRequests(): Boolean { assertTrue(Bukkit.isPrimaryThread()); return true }
    fun getMembers(): List<SqlNativeMember> {
        assertTrue(Bukkit.isPrimaryThread())
        return memberIds.map(::SqlNativeMember)
    }
    fun getCustomData(key: String): Optional<String> {
        if (!dialogIo) assertFalse(Bukkit.isPrimaryThread())
        if (key == JustTeamsGateway.TAB_BACKGROUND) tabReads.incrementAndGet()
        val value = custom[key]
        if (!dialogIo) delay.getAndSet(null)?.pause()
        return Optional.ofNullable(value)
    }
    fun setCustomData(key: String, value: Any): Boolean = error("Expected native String overload for $key and $value")
    fun setCustomData(key: String, value: String): Boolean {
        if (!dialogIo) assertFalse(Bukkit.isPrimaryThread())
        if (!acknowledgeOnly) custom[key] = value
        return true
    }
}

class SqlNativeMember(private val id: UUID) {
    enum class Role { MEMBER }

    fun getPlayerUuid(): UUID { assertTrue(Bukkit.isPrimaryThread()); return id }
    fun getRole(): Role = Role.MEMBER
    fun isOnline(): Boolean = Bukkit.getPlayer(id) != null
}

interface TeamLevelDirectory {
    fun getLevelDirectory(): Path
}

private fun writePlayerName(directory: Path, id: UUID, name: String) {
    DataOutputStream(GZIPOutputStream(Files.newOutputStream(directory.resolve("$id.dat")))).use { nbt ->
        nbt.writeByte(10) // Root TAG_Compound
        nbt.writeUTF("")
        nbt.writeByte(10) // Nested TAG_Compound
        nbt.writeUTF("bukkit")
        nbt.writeByte(8) // TAG_String
        nbt.writeUTF("lastKnownName")
        nbt.writeUTF(name)
        nbt.writeByte(0) // End bukkit
        nbt.writeByte(0) // End root
    }
}

private fun sqlTeamSnapshot(raw: Any, owner: UUID) = TeamSnapshot(
    raw, 7, "Team", "T", "", owner, 1, 0L, 0.0, 2, 2,
    setOf(owner), setOf("settlement"), 0L, false, false, false, true, emptyList(), emptyList(), emptyList(), emptySet(),
)
