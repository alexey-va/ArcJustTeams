package ru.ruscrafting.justteams

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import me.clip.placeholderapi.PlaceholderAPI
import org.bukkit.Bukkit
import org.bukkit.event.player.PlayerQuitEvent
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TeamTabTagsTest {
    @Test
    fun `TAB publishes native snapshots independently and retires a clan on failure leave or quit`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ClanTab")
            val first = paper.addPlayer("GrocerMC")
            val second = paper.addPlayer("AnechkaVishnya")
            val nobody = paper.addPlayer("CrixLab")
            val playerId = first.uniqueId
            mockkStatic(PlaceholderAPI::class)
            try {
                var afk = false
                val prefix = "&f\uE5AB&r"
                for (target in listOf(first, second, nobody)) {
                    every { PlaceholderAPI.setPlaceholders(target, "%luckperms_prefix%") } returns prefix
                    every { PlaceholderAPI.setPlaceholders(target, "%cmi_user_afk%") } answers { if (afk) "§6Да" else "Нет" }
                    every { PlaceholderAPI.setPlaceholders(target, "%cmi_user_nickname%") } returns "&l${target.name}"
                    every { PlaceholderAPI.setPlaceholders(target, "%cmi_user_cleannickname%") } returns target.name
                }
                LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                    BudgetedTaskQueue(tasks).use { queue ->
                        var broken = false
                        var joined = true
                        val tags = TeamTabTags(plugin, queue) { target ->
                            assertTrue(Bukkit.isPrimaryThread())
                            when (target) {
                                first -> if (broken) error("Unavailable") else if (joined) TabClan(1, "TST") else null
                                second -> TabClan(2, "§aMIR")
                                else -> null
                            }
                        }
                        fun refresh() {
                            tags.refresh()
                            paper.server.scheduler.performTicks(8)
                        }
                        refresh()
                        val boldEdge = measureTabRow(prefix, "&l${second.name}", "§aMIR", tabClanColor(2)).edge
                        val bold = measureTabRow(prefix, "&lGrocerMC", "TST", tabClanColor(1)).suffix(boldEdge)
                        val snapshot = checkNotNull(CompletableFuture.supplyAsync { tags.view(playerId) }.join())
                        assertEquals(bold, snapshot.suffix)
                        assertTrue("TST" in snapshot.chat && '\uE2F2' in snapshot.chat)
                        assertEquals(null, tags.view(nobody.uniqueId))
                        broken = true
                        afk = true
                        refresh()
                        assertEquals(null, tags.view(playerId))
                        assertEquals(measureTabRow(prefix, second.name, "§aMIR", tabClanColor(2)).suffix(160), tags.view(second.uniqueId)?.suffix)
                        broken = false
                        refresh()
                        val short = measureTabRow(prefix, first.name, "TST", tabClanColor(1))
                        assertEquals(short.suffix(160), tags.view(playerId)?.suffix)
                        tags.onQuit(mockk<PlayerQuitEvent> { every { player } returns second })
                        assertEquals(null, tags.view(second.uniqueId))
                        second.disconnect()
                        refresh()
                        assertEquals(short.suffix(131), tags.view(playerId)?.suffix)
                        assertEquals(snapshot.chat, tags.view(playerId)?.chat)
                        assertEquals(snapshot.badge, tags.view(playerId)?.badge)
                        joined = false
                        refresh()
                        assertEquals(null, tags.view(playerId))
                    }
                }
            } finally {
                unmockkStatic(PlaceholderAPI::class)
            }
        }
    }
}
