package ru.ruscrafting.justteams

import io.mockk.every
import io.mockk.mockk
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.command.BlockCommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import ru.arc.paper.testing.MockBukkitTestRuntime

class ArcJustTeamsCommandCompletionTest {
    @Test
    fun `clans and clanmenu keep the public menu and restrict status before reading it`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.server.pluginManager.loadPlugin(ArcJustTeamsPlugin::class.java) as ArcJustTeamsPlugin
            val command = checkNotNull(plugin.getCommand("clans"))
            assertTrue("clanmenu" in command.aliases)
            plugin.saveDefaultConfig()
            var status = TeamCommandStatus(true, 3, true, true, 2, true, 1, true, 12, false, false)
            var opened = 0
            var reads = 0
            val handler = TeamCommand(plugin.pluginMeta.version, Texts(plugin), { opened++ }) { reads++; status }
            val op = mockk<Player>(relaxed = true)
            val player = mockk<Player>(relaxed = true)
            val offline = mockk<Player>(relaxed = true)
            val remote = mockk<RemoteConsoleCommandSender>(relaxed = true)
            val block = mockk<BlockCommandSender>(relaxed = true)
            val console = mockk<ConsoleCommandSender>(relaxed = true)
            every { op.isOp } returns true
            every { op.isOnline } returns true
            every { player.isOnline } returns true
            every { player.hasPermission("arcjustteams.use") } returns true
            for (sender in listOf(op, offline, remote, block)) {
                every { sender.hasPermission(any<String>()) } returns true
            }
            for (sender in listOf(player, op, offline, remote, block, console)) {
                val messages = mutableListOf<String>()
                every { sender.sendMessage(any<Component>()) } answers {
                    messages += PlainTextComponentSerializer.plainText().serialize(firstArg())
                }
                every { sender.sendMessage(any<String>()) } answers { messages += firstArg<String>() }
                for (alias in listOf("clans", "clanmenu")) {
                    fun complete(vararg args: String) = handler.onTabComplete(sender, command, alias, args)
                    fun execute(vararg args: String) = handler.onCommand(sender, command, alias, args)
                    val admin = sender === op || sender === console
                    val before = reads
                    assertEquals(admin, "admin" in complete(""))
                    assertEquals(if (sender === console) listOf("debug") else emptyList(), complete("De"))
                    assertEquals(emptyList(), complete("debug", ""))
                    assertEquals(emptyList(), complete("admin", "de"))
                    assertEquals(emptyList(), complete("Tar"))
                    messages.clear()
                    assertTrue(execute("admin", "debug"))
                    assertTrue(execute("help", "debug"))
                    assertTrue(execute("DeBuG", "extra"))
                    assertTrue(execute("DeBuG"))
                    if (sender === console) {
                        val debug = messages.single()
                        listOf("ARCJUSTTEAMS_DEBUG version=", "ready=true", "land_syncs=3", "party_preparations=1",
                            "nameplate_identities=12", "min_members=2").forEach { assertTrue(it in debug) }
                    } else assertEquals(emptyList(), messages)
                    messages.clear()
                    assertTrue(execute("AdMiN"))
                    if (admin) assertEquals(listOf("Кланы · Идёт сверка поселений. Кланов — 3.",
                        "Для зачёта вылазки — от 2 игроков клана."), messages)
                    else {
                        assertEquals(before, reads)
                        assertTrue(messages.isEmpty())
                    }
                }
            }
            assertEquals(0, opened)
            assertTrue(handler.onCommand(player, command, "clans", emptyArray()))
            assertEquals(1, opened)

            val messages = mutableListOf<String>()
            every { console.sendMessage(any<Component>()) } answers {
                messages += PlainTextComponentSerializer.plainText().serialize(firstArg())
            }
            every { console.sendMessage(any<String>()) } answers { messages += firstArg<String>() }
            status = status.copy(landSyncs = null, landSweep = null, dungeonTracking = false)
            assertTrue(handler.onCommand(console, command, "clans", arrayOf("admin")))
            assertEquals(listOf("Кланы · Связь с поселениями отключена.", "Учёт вылазок отключён."), messages)
            messages.clear()
            assertTrue(handler.onCommand(console, command, "clans", arrayOf("debug")))
            assertTrue("land_syncs=unavailable" in messages.single())
            messages.clear()
            status = status.copy(ready = false)
            assertTrue(handler.onCommand(console, command, "clans", arrayOf("admin")))
            assertEquals("Кланы временно недоступны.", messages.single())
        }
    }
}
