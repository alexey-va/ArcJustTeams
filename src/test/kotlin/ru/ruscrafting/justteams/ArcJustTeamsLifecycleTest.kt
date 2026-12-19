package ru.ruscrafting.justteams

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.config.ConfigManager
import ru.arc.core.BoundedAsyncExecutor
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TestTaskScheduler
import ru.arc.paper.runtime.PaperPluginRuntime
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.paper.testing.RecordingPaperNameplateDisplayFactory
import ru.arc.paper.testing.loadPlugin
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.logging.Handler
import java.util.logging.LogRecord

class ArcJustTeamsLifecycleTest {
    @Test
    fun `disable retires a pending nameplate capture before the shared queue cancels work`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.loadSimplePlugin(NameplateLifecyclePlugin::class.java)
            paper.addPlayer("Pending")
            plugin.scheduler.tick(4)
            assertTrue(plugin.plates.refreshing)
            val pending = plugin.queue.submit({ true }) { false }
            paper.server.pluginManager.disablePlugin(plugin)

            assertTrue(pending.isCancelled)
            assertFalse(plugin.plates.refreshing)
            assertFalse(plugin.plates.refreshFailed)
            assertTrue(plugin.events.none { it.thrown != null })
            assertTrue(plugin.plates.cleanup.isDone)
            plugin.onDisable()
            assertEquals(1, plugin.packetCleanups)
        }
    }

    @Test
    fun `losing the queue while capture is active still reports cancellation`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.loadSimplePlugin(NameplateLifecyclePlugin::class.java)
            paper.addPlayer("Active")
            plugin.scheduler.tick(4)
            assertTrue(plugin.plates.refreshing)
            plugin.queue.close()
            assertTrue(plugin.plates.refreshFailed)
            val warning = plugin.events.single { "Clan nameplate capture failed" in it.message }
            assertTrue(warning.thrown is CancellationException)
        }
    }

    @Test
    fun `live capture errors are reported and recover and a failing resource cannot block cleanup`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.loadSimplePlugin(NameplateLifecyclePlugin::class.java)
            paper.addPlayer("Retry")
            val capture = IllegalStateException("capture failed")
            plugin.captureFailure = capture
            plugin.scheduler.tick(4)
            paper.performTicks(2)
            assertTrue(plugin.plates.refreshFailed)
            assertSame(capture, plugin.events.single { "Clan nameplate capture failed" in it.message }.thrown)
            plugin.captureFailure = null
            plugin.scheduler.tick(4)
            paper.performTicks(2)
            assertFalse(plugin.plates.refreshFailed)

            val failure = IllegalStateException("resource close failed")
            plugin.closeFailure = failure
            val pending = plugin.queue.submit({ true }) { false }
            paper.server.pluginManager.disablePlugin(plugin)
            assertSame(failure, plugin.events.single { "Could not close ArcJustTeams" in it.message }.thrown.cause)
            assertTrue(pending.isCancelled)
            assertEquals(1, plugin.packetCleanups)
        }
    }

    @Test
    fun `maintenance configuration is sequential and failure disables before enable returns`() {
        MockBukkitTestRuntime.open().use { paper ->
            paper.createSimplePlugin("justTeams")
            var preparations = 0
            mockkStatic(ConfigManager::class)
            every { ConfigManager.of(any(), any()) } answers {
                assertTrue(Bukkit.isPrimaryThread())
                preparations++
                throw IllegalStateException("isolated team locale preparation failure")
            }
            try {
                val plugin = paper.loadPlugin<ArcJustTeamsPlugin>()
                assertFalse(plugin.isEnabled)
                assertEquals(1, preparations)
                plugin.onDisable()
                assertEquals(1, preparations)
            } finally {
                unmockkStatic(ConfigManager::class)
                ConfigManager.clear()
            }
        }
    }
}

/** Drive the real plugin lifecycle and queue, with a controllable capture timer and no third-party plugins. */
open class NameplateLifecyclePlugin : ArcJustTeamsPlugin() {
    val scheduler = TestTaskScheduler()
    internal lateinit var plates: TeamNameplateRuntime
    internal lateinit var queue: BudgetedTaskQueue
    val events = mutableListOf<LogRecord>()
    var packetCleanups = 0
    var captureFailure: Exception? = null
    var closeFailure: Exception? = null

    override fun finishEnable(
        lifecycle: PaperPluginRuntime,
        worker: BoundedAsyncExecutor,
        tasks: LifecycleTaskScope,
        texts: Texts,
        nativeWork: BudgetedTaskQueue,
    ) {
        queue = nativeWork
        logger.addHandler(object : Handler() {
            override fun publish(record: LogRecord) { events.add(record) }
            override fun flush() = Unit
            override fun close() = Unit
        })
        val teams = mockk<JustTeamsGateway>()
        every { teams.nameplateTeam(any()) } answers {
            captureFailure?.let { throw it }
            null
        }
        plates = lifecycle.own(TeamNameplateRuntime(this, teams, texts, scheduler, nativeWork,
            { _, _ -> TeamPvpState.UNKNOWN }, { TeamNameplateIdentity(Component.empty(), Component.text(it.name)) },
            teamNameplateOptions(), RecordingPaperNameplateDisplayFactory()) {
            packetCleanups++
            CompletableFuture.completedFuture(null)
        })
        lifecycle.own(AutoCloseable { closeFailure?.let { throw it } })
        lifecycle.ready()
    }
}
