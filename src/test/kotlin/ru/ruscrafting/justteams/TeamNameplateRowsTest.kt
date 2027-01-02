package ru.ruscrafting.justteams

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.arc.nameplate.PlayerNameplateRegistry
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class TeamNameplateRowsTest {
    @Test
    fun widestBadgeFitsWithoutRecolouringTheNickname() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("WidePlate")
            plugin.saveDefaultConfig()
            val target = paper.addPlayer("W".repeat(16))
            val white = Component.text(target.name, TextColor.color(0xffffff))
            val rows = TeamNameplateRows(Texts(plugin)) { TeamNameplateIdentity(Component.empty(), white) }
            val registry = PlayerNameplateRegistry(1, 3, 256)
            for (style in TabBackground.entries) {
                val badge = checkNotNull(measureTabRow("", target.name, "W".repeat(8), "#c6a0ff", style).publish(210)).badge
                val identity = rows.common(target, badge).single { it.key == TeamNameplateRows.IDENTITY }
                assertEquals(plain(badge) + " " + target.name, plain(identity.content))
                assertEquals(white, identity.content.children().last())
                registry.upsert(target.uniqueId, identity)
                assertEquals(plain(identity.content), plain(checkNotNull(registry.snapshot(target.uniqueId)).content))
            }
            assertEquals(white, rows.common(target, null).single { it.key == TeamNameplateRows.IDENTITY }.content)
        }
    }

    @Test
    fun `a shared variant follows client language, fallback, PvP state and the current snapshot`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ArcJustTeamsVariants")
            plugin.saveDefaultConfig()
            val lang = plugin.dataFolder.resolve("lang").also { it.mkdirs() }
            for (locale in listOf("ru", "en")) {
                lang.resolve("$locale.yml").writeText("nameplate:\n  pvp-allowed: '$locale'\n  pvp-clan: 'clan'\n")
            }
            val rows = TeamNameplateRows(Texts(plugin)) { error("No identity needed for a viewer") }
            val common = Component.text("Target")
            val viewer = paper.addPlayer("Viewer").apply { setLocale(Locale.US) }
            val other = paper.addPlayer("Other")
            val first = rows.forViewer(viewer, common, TeamPvpState.ALLOWED)
            assertEquals("Target · ru", plain(first))
            assertSame(first, rows.forViewer(other, common, TeamPvpState.ALLOWED))
            plugin.config.set("locale.use-client-locale", true)
            assertEquals("Target · en", plain(rows.forViewer(viewer, common, TeamPvpState.ALLOWED)))
            viewer.setLocale(Locale.GERMAN)
            assertEquals("Target · ru", plain(rows.forViewer(viewer, common, TeamPvpState.ALLOWED)))
            plugin.config.set("locale.default", "en")
            assertEquals("Target · en", plain(rows.forViewer(viewer, common, TeamPvpState.ALLOWED)))
            assertEquals("Target · clan", plain(rows.forViewer(viewer, common, TeamPvpState.CLAN)))
            assertEquals("New · clan", plain(rows.forViewer(viewer, Component.text("New"), TeamPvpState.CLAN)))
        }
    }

    @Test
    fun `three rows keep rank above clan and real nickname and viewer scoped PvP below`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ArcJustTeamsRows")
            plugin.saveDefaultConfig()
            val target = paper.addPlayer("Target")
            val viewer = paper.addPlayer("Viewer")
            target.health = 18.25
            target.displayName(Component.text("AFK Target"))
            val rank = Component.text("\uE5A7", TextColor.color(0xffffff))
            val rows = TeamNameplateRows(Texts(plugin)) {
                TeamNameplateIdentity(rank, Component.text(it.name, TextColor.color(0xffffff)))
            }
            val commonRows = rows.common(target, Component.text("<red>TAG"))
            val registry = PlayerNameplateRegistry(1, 3, 160)
            commonRows.reversed().forEach { registry.upsert(target.uniqueId, it) }
            val common = checkNotNull(registry.snapshot(target.uniqueId)).content

            assertEquals(listOf(TeamNameplateRows.RANK, TeamNameplateRows.IDENTITY, TeamNameplateRows.HEALTH),
                checkNotNull(registry.snapshot(target.uniqueId)).layers.map { it.key })
            assertEquals(rank, commonRows.single { it.key == TeamNameplateRows.RANK }.content)
            assertEquals("<red>TAG Target", plain(commonRows.single { it.key == TeamNameplateRows.IDENTITY }.content),
                "A team tag must remain literal text before the real nickname on the same row")
            assertEquals("\uE5A7\n<red>TAG Target\n19/20 ❤", plain(common))
            val pvpIcons = mapOf(
                TeamPvpState.ALLOWED to "⚔",
                TeamPvpState.WORLD to "⛨",
                TeamPvpState.CLAN to "⛨",
                TeamPvpState.ALLY to "⛨",
                TeamPvpState.PROTECTED to "⛨",
                TeamPvpState.LANDS to "⛨",
                TeamPvpState.UNKNOWN to "?",
            )
            for (locale in listOf("ru", "en")) {
                plugin.config.set("locale.default", locale)
                for ((state, icon) in pvpIcons) {
                    val content = rows.forViewer(viewer, common, state)
                    assertEquals("\uE5A7\n<red>TAG Target\n19/20 ❤ · $icon", plain(content),
                        "$locale/$state must append one icon without PvP prose or an extra row")
                    val color = when (state) {
                        TeamPvpState.ALLOWED -> 0xff6b61
                        TeamPvpState.UNKNOWN -> 0xe8dfd2
                        else -> 0x9bd48d
                    }
                    assertEquals(TextColor.color(color), content.children().last().color(), "$locale/$state icon color")
                }
            }
            assertEquals(listOf(TeamNameplateRows.RANK, TeamNameplateRows.IDENTITY, TeamNameplateRows.HEALTH),
                rows.common(target, null).map { it.key })
            val unranked = TeamNameplateRows(Texts(plugin)) { TeamNameplateIdentity(Component.empty(), Component.text(it.name)) }
            assertEquals(listOf(TeamNameplateRows.IDENTITY, TeamNameplateRows.HEALTH),
                unranked.common(target, null).map { it.key })
        }
    }

    @Test
    fun `absorption is distinguished from ordinary health and control characters cannot add rows`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ArcJustTeamsAbsorption")
            plugin.saveDefaultConfig()
            val target = paper.addPlayer("Target")
            target.absorptionAmount = 3.5
            val rows = TeamNameplateRows(Texts(plugin)) {
                TeamNameplateIdentity(Component.text("RANK\n"), Component.text(it.name))
            }.common(target, Component.text("A\nB"))
            assertEquals("RANK ", plain(rows.first().content))
            assertEquals("A B Target", plain(rows.single { it.key == TeamNameplateRows.IDENTITY }.content))
            assertEquals("20/20 ❤ +4", plain(rows.last().content))
        }
    }

    private fun plain(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
}
