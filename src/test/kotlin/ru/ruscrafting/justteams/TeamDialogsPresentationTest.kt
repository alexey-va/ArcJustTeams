package ru.ruscrafting.justteams

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentIteratorType
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.BudgetedTaskQueue
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.menu.DialogTextLayout
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TeamDialogsPresentationTest {
    @Test
    fun `background picker previews the clan and preserves settings access and navigation`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ClanBadges")
            plugin.saveDefaultConfig()
            val player = paper.addPlayer("GrocerMC")
            val team = TeamSnapshot(Any(), 4, "Северный союз", "TST", "", player.uniqueId,
                1, 0, 0.0, 1, 1, setOf(player.uniqueId), emptySet(),
                0, false, false, false, false, emptyList(), emptyList(), emptyList(), emptySet())
            var editable = true
            var selected = TabBackground.GRAPHITE
            val teams = mockk<JustTeamsGateway>()
            every { teams.team(player.uniqueId) } returns team
            every { teams.elevated(team, player.uniqueId) } answers { editable }
            every { teams.canSetTabBackground(player, team.id) } answers { editable }
            every { teams.tabClan(player) } answers { TabClan(team.id, "§#64E7D2TST", selected) }
            every { teams.tabBackground(team.id) } answers { selected }
            every { teams.loadTabBackground(player, team.id) } answers { CompletableFuture.completedFuture(selected) }
            val saving = CompletableFuture<Boolean>()
            every { teams.setTabBackground(player, team.id, TabBackground.CROWN) } returns saving
            val runtime = mockk<PaperDialogRuntime>(relaxed = true)
            lateinit var screen: PaperDialogScreen
            every { runtime.willReturnAfterShow(player, any(), false) } returns true
            every { runtime.openInFlow(any(), any(), any(), any(), any()) } answers { screen = secondArg() }
            LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                val dialogs = TeamDialogs(runtime, Texts(plugin), teams, null, null, tasks, 2,
                    mockk(relaxed = true), BudgetedTaskQueue(tasks), mockk(relaxed = true))
                fun click(id: String) {
                    screen.buttons.single { it.id.value == id }.onClick.handle(mockk())
                    paper.performTicks(2)
                }
                dialogs.begin(player)
                click("settings")
                assertEquals(listOf("tag", "description", "public", "pvp", "glow", "background"),
                    screen.buttons.map { it.id.value })
                click("background")
                assertEquals(2, screen.columns)
                assertEquals("back", screen.exitButton?.id?.value)
                assertEquals(TabBackground.entries.map { "bg_${it.key}" }, screen.buttons.map { it.id.value })
                assertTrue(screen.buttons.all { it.width == 143 && "TST" in plain(it.label) })
                assertEquals("bg_graphite", screen.buttons.single { '✔' in plain(it.label) }.id.value)
                export(screen, "background")
                click("bg_crown")
                assertTrue(screen.buttons.isEmpty())
                dialogs.begin(player)
                selected = TabBackground.CROWN
                saving.complete(true)
                paper.performTicks(2)
                assertEquals("arcjustteams.root", screen.id)
                every { teams.tabClan(player) } throws IllegalStateException("Placeholder unavailable")
                click("settings")
                click("background")
                assertEquals("bg_crown", screen.buttons.single { '✔' in plain(it.label) }.id.value)
                assertTrue(screen.buttons.all { "TST" in plain(it.label) })
                editable = false
                click("bg_ember")
                assertTrue(screen.buttons.isEmpty())
                verify(exactly = 1) { teams.setTabBackground(any(), any(), any()) }
                val fallback = TeamDialogLayout.forStatus(Status.DECLINED).backgroundLabel(
                    TabClan(team.id, team.tag), selected, Component.text("Корона"), true)
                assertEquals("✔ Корона", raw(fallback))
            }
        }
    }

    @Test
    fun `clan choices show how to start and preserve the actual parent`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ClanChoices")
            plugin.saveDefaultConfig()
            val player = paper.addPlayer("Newcomer")
            player.addAttachment(plugin, "arcjustteams.use", true)
            val teams = mockk<JustTeamsGateway> { every { team(player.uniqueId) } returns null }
            val screens = mutableListOf<PaperDialogScreen>()
            val runtime = mockk<PaperDialogRuntime>(relaxed = true)
            every { runtime.willReturnAfterShow(player, any(), false) } returns true
            every { runtime.openInFlow(any(), any(), any(), any(), any()) } answers { screens += secondArg<PaperDialogScreen>() }
            LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                val texts = Texts(plugin)
                fun checkJoinNotices() {
                    for (key in listOf("browse.unavailable", "browse.unconfirmed")) {
                        assertTrue(requireNotNull(DialogTextLayout.naturalWidth(texts.get(player, key))) <= 270, key)
                    }
                }
                checkJoinNotices()
                val dialogs = TeamDialogs(runtime, texts, teams, null, null, tasks, 2,
                    mockk(relaxed = true), BudgetedTaskQueue(tasks), mockk(relaxed = true))
                dialogs.begin(player)
                val screen = screens.single()
                assertEquals("Кланы", plain(screen.externalTitle))
                assertEquals(listOf("create", "browse"), screen.buttons.map { it.id.value })
                assertEquals("back", screen.exitButton?.id?.value)
                assertEquals(listOf("Создать клан ›", "Найти клан ›"), screen.buttons.map { plain(it.label) })
                assertTrue("по заявке" in plain(screen.body.single().text))
                assertEquals(2, screen.columns)
                export(screen, "empty")
                screen.buttons.first().onClick.handle(mockk())
                val form = screens.last()
                assertEquals("arcjustteams.create", form.id)
                assertEquals(listOf("name", "tag"), form.inputs.map { it.id.value })
                export(form, "create")

                every { teams.browseTeamsAsync() } returns CompletableFuture.completedFuture(listOf(
                    TeamBrowseSnapshot("Вольный ветер", "ВЕТР", 4, true, points = 1250),
                    TeamBrowseSnapshot("Кедровый лес", "КЕДР", 7, false, points = 940),
                    TeamBrowseSnapshot("Дозор", "ДЗР", 2, true, points = 480),
                ))
                screen.buttons.last().onClick.handle(mockk())
                paper.performTicks(2)
                val catalog = screens.last()
                assertEquals("arcjustteams.browse", catalog.id)
                assertEquals(1, catalog.columns)
                assertEquals("#1 [ВЕТР] Вольный ветер Вступить", plain(catalog.buttons.first().label))
                assertEquals("#2 [КЕДР] Кедровый лес Подать заявку", plain(catalog.buttons[1].label))
                assertTrue("по заявке · 7 уч." in plain(catalog.buttons[1].tooltip))
                assertTrue("940 очков" in plain(catalog.buttons[1].tooltip))
                export(catalog, "browse")
                verify(exactly = 0) { teams.tryJoin(any(), any()) }

                val ranked = List(15) { TeamBrowseSnapshot("Клан${it + 1}", "TAG", it + 1, it % 2 == 0, id = it + 1) }
                every { teams.browseTeamsAsync() } returns CompletableFuture.completedFuture(ranked)
                screen.buttons.last().onClick.handle(mockk())
                paper.performTicks(2)
                screens.last().buttons.single { it.id.value == "next" }.onClick.handle(mockk())
                paper.performTicks(2)
                val middle = screens.last()
                assertEquals(8, middle.buttons.size)
                assertEquals(listOf("previous", "next"), middle.buttons.takeLast(2).map { it.id.value })
                assertTrue(plain(middle.buttons.first().label).startsWith("#7 "))
                export(middle, "browse-middle")
                every { teams.prepareJoinAsync("Клан8") } returns CompletableFuture.completedFuture(true)
                every { teams.teamFor(player.uniqueId) } returns null
                every { teams.tryJoin(player, ranked[7]) } returns true
                every { teams.hasJoinRequest(player.uniqueId, ranked[7]) } returns true
                middle.buttons[1].onClick.handle(mockk())
                assertTrue(screens.last().buttons.isEmpty())
                paper.performTicks(22)
                verify(exactly = 1) { teams.tryJoin(player, ranked[7]) }
                assertEquals("arcjustteams.root", screens.last().id)
                assertTrue(plain(screens.last().body.first().text).contains("Запрос отправлен"))

                every { teams.hasJoinRequest(player.uniqueId, ranked[7]) } returns false
                middle.buttons[1].onClick.handle(mockk())
                paper.performTicks(25)
                assertEquals("arcjustteams.browse", screens.last().id)
                assertTrue(plain(screens.last().title).contains("Не удалось подтвердить"))
                assertTrue(plain(screens.last().buttons.first().label).startsWith("#7 "))
                export(screens.last(), "browse-declined")
                every { teams.tryJoin(player, ranked[7]) } returns false
                screens.last().buttons[1].onClick.handle(mockk())
                paper.performTicks(5)
                assertTrue(plain(screens.last().title).contains("клан недоступен"))
                export(screens.last(), "browse-stale")
                verify(exactly = 2) { teams.hasJoinRequest(player.uniqueId, ranked[7]) }

                every { runtime.willReturnAfterShow(player, any(), false) } returns false
                val plainDialogs = TeamDialogs(runtime, Texts(plugin), teams, null, null, tasks, 2,
                    mockk(relaxed = true), BudgetedTaskQueue(tasks), mockk(relaxed = true)) { TeamDialogLayout.forStatus(Status.DECLINED) }
                plainDialogs.begin(player)
                val fallback = screens.last()
                assertEquals("close", fallback.exitButton?.id?.value)
                assertEquals("Закрыть", plain(requireNotNull(fallback.exitButton).label))
                assertEquals(screen.buttons.map { it.id to it.width }, fallback.buttons.map { it.id to it.width })
                val visible = listOf(fallback.title, fallback.body.single().text) + fallback.buttons.map { it.label }
                assertTrue(visible.none { raw(it).contains(Regex("\\p{Co}")) })
                fallback.buttons.first().onClick.handle(mockk())
                assertEquals("arcjustteams.create", screens.last().id)

                plugin.config.set("locale.use-client-locale", true)
                player.setLocale(Locale.US)
                checkJoinNotices()
                dialogs.begin(player)
                val english = screens.last()
                assertEquals("Clans", plain(english.externalTitle))
                assertEquals(listOf("Create a clan ›", "Find a clan ›"), english.buttons.map { plain(it.label) })
                export(english, "empty-english")
            }
        }
    }

    @Test
    fun `only the selected clan roster proves membership and abandoning lookup prevents dispatch`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ClanConfirmation")
            plugin.saveDefaultConfig()
            val player = paper.addPlayer("Guest")
            player.addAttachment(plugin, "arcjustteams.use", true)
            val selected = TeamBrowseSnapshot("RiverWatch", "RIV", 1, true, id = 4)
            val joined = TeamSnapshot(Any(), 4, "RiverWatch", "RIV", "", player.uniqueId,
                1, 0, 0.0, 1, 1, setOf(player.uniqueId), emptySet(),
                0, true, false, false, false, emptyList(), emptyList(), emptyList(), emptySet())
            var membership: TeamSnapshot? = null
            val teams = mockk<JustTeamsGateway>()
            every { teams.team(player.uniqueId) } answers { membership }
            every { teams.teamFor(player.uniqueId) } answers { membership?.raw }
            every { teams.browseTeamsAsync() } returns CompletableFuture.completedFuture(listOf(selected))
            every { teams.prepareJoinAsync(selected.name) } returns CompletableFuture.completedFuture(true)
            every { teams.tryJoin(player, selected) } returns true
            every { teams.clearOwnInvite(player.uniqueId) } returns Unit
            val runtime = mockk<PaperDialogRuntime>(relaxed = true)
            lateinit var screen: PaperDialogScreen
            every { runtime.openInFlow(any(), any(), any(), any(), any()) } answers { screen = secondArg() }
            LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                val dialogs = TeamDialogs(runtime, Texts(plugin), teams, null, null, tasks, 2,
                    mockk(relaxed = true), BudgetedTaskQueue(tasks), mockk(relaxed = true))
                fun beginJoin() {
                    membership = null
                    dialogs.begin(player)
                    screen.buttons.single { it.id.value == "browse" }.onClick.handle(mockk())
                    paper.performTicks(2)
                    screen.buttons.single { it.id.value == "join_0" }.onClick.handle(mockk())
                    paper.performTicks(2)
                }
                for (actual in listOf(joined, joined.copy(id = 5), joined.copy(memberIds = emptySet()))) {
                    beginJoin()
                    membership = actual
                    paper.performTicks(21)
                    assertEquals("arcjustteams.root", screen.id)
                    assertEquals(actual == joined, screen.body.any { "Ты вступил в клан" in plain(it.text) })
                    if (actual == joined) export(screen, "browse-joined")
                }
                verify(exactly = 1) { teams.clearOwnInvite(player.uniqueId) }
                val lookup = CompletableFuture<Boolean>()
                every { teams.prepareJoinAsync(selected.name) } returns lookup
                beginJoin()
                dialogs.begin(player)
                lookup.complete(true)
                paper.performTicks(25)
                assertEquals("arcjustteams.root", screen.id)
                verify(exactly = 3) { teams.tryJoin(player, selected) }
                verify(exactly = 0) { teams.hasJoinRequest(any(), any()) }
            }
        }
    }

    @Test
    fun `root retains all clan facts and named trips for zero one and two settlements`() {
        MockBukkitTestRuntime.open().use { paper ->
            val plugin = paper.createSimplePlugin("ClanPresentation")
            plugin.saveDefaultConfig()
            val player = paper.addPlayer("ClanOwner")
            val texts = Texts(plugin)
            val teams = mockk<JustTeamsGateway>()
            val lands = mockk<LandsBridge>()
            val team = TeamSnapshot(Any(), 4, "Северный союз", "NORD", "", player.uniqueId,
                3, 2450L, 12000.0, 12, 5, setOf(player.uniqueId), setOf("oak", "coast"),
                18L, false, false, true, true, emptyList(), emptyList(), emptyList(), setOf("speed"))
            every { teams.team(player.uniqueId) } returns team
            every { lands.linked(team.landIds) } returns listOf(
                TeamLand("oak", "Дубовая долина", 12), TeamLand("coast", "Северная пристань", 9),
            )
            val screens = mutableListOf<PaperDialogScreen>()
            val runtime = mockk<PaperDialogRuntime>(relaxed = true)
            every { runtime.willReturnAfterShow(player, any(), false) } returns true
            every { runtime.openInFlow(any(), any(), any(), any(), any()) } answers { screens += secondArg<PaperDialogScreen>() }
            LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                val dialogs = TeamDialogs(runtime, texts, teams, lands, null, tasks, 2,
                    mockk(relaxed = true), BudgetedTaskQueue(tasks), mockk(relaxed = true))
                dialogs.begin(player)
                val root = screens.single()
                assertEquals("arcjustteams.root", root.id)
                assertEquals("Клан [NORD] Северный союз", plain(root.externalTitle))
                val content = root.body.joinToString("\n") { plain(it.text) }
                listOf("Участники", "В сети", "Вылазки", "Уровень", "Очки", "Усиления").forEach {
                    assertTrue(it in content, "Missing $it in root")
                }
                assertEquals(listOf("members", "allies", "quests", "dungeons", "upgrades", "buffs", "lands", "settings", "spawn_0", "spawn_1"),
                    root.buttons.map { it.id.value })
                assertTrue(root.buttons.all { !it.closeDialogBeforeAction })
                assertEquals(2, root.columns)
                assertEquals(listOf("Дубовая долина", "Северная пристань"), root.buttons.takeLast(2).map { plain(it.label) })
                assertTrue("Жителей — 12" in plain(root.buttons[8].tooltip))
                assertTrue("Жителей — 9" in plain(root.buttons[9].tooltip))
                export(root, "root")
                dialogs.open(player, "browse.joined")
                val joined = screens.last()
                assertEquals(10, joined.buttons.size)
                assertEquals(4, plain(joined.body.single().text).lines().size)
                export(joined, "browse-joined-with-lands")
                plugin.config.set("locale.use-client-locale", true)
                player.setLocale(Locale.US)
                dialogs.begin(player)
                assertEquals(2, screens.last().columns)
                export(screens.last(), "root-english")
                plugin.config.set("locale.use-client-locale", false)

                every { lands.linked(team.landIds) } returns listOf(TeamLand("oak", "Дубовая долина", 12))
                dialogs.begin(player)
                val partial = screens.last()
                val fill = partial.buttons.last()
                assertEquals("fill_end", fill.id.value)
                assertTrue(raw(fill.label).contains(Character.toString(0xF9091)))
                assertEquals(Component.empty(), fill.tooltip)
                export(partial, "root-one")

                every { lands.linked(team.landIds) } returns emptyList()
                dialogs.begin(player)
                assertEquals(8, screens.last().buttons.size)
                export(screens.last(), "root-none")
                verify(exactly = 0) { lands.travel(any(), any()) }

                every { teams.buffs(team) } returns listOf(
                    TeamBuffSnapshot("Speed I", true, 0, "speed"),
                    TeamBuffSnapshot("Regeneration I", false, 0, "regeneration"),
                    TeamBuffSnapshot("Haste I", false, 100, "haste"),
                    TeamBuffSnapshot("Resistance I", false, 150, "resistance"),
                    TeamBuffSnapshot("Strength I", false, 200, "strength"),
                    TeamBuffSnapshot("+10% Mining XP", false, 150, "mining_xp"),
                    TeamBuffSnapshot("Fire Resistance", false, 150, "fire_resistance"),
                )
                every { teams.buffLimits() } returns Triple(2, 3, 20)
                every { teams.buffEditingAvailable() } returns false
                root.buttons.single { it.id.value == "buffs" }.onClick.handle(mockk())
                val buffs = screens.last()
                assertEquals("arcjustteams.buffs", buffs.id)
                assertEquals("✔ Скорость I ›", plain(buffs.buttons.first().label))
                assertEquals(7, buffs.buttons.count { it.id.value != "fill_end" })
                export(buffs, "buffs")
                buffs.buttons.first().onClick.handle(mockk())
                val detail = screens.last()
                assertEquals("arcjustteams.buff", detail.id)
                assertEquals("Скорость I", plain(detail.externalTitle))
                assertTrue(detail.buttons.isEmpty(), "Unavailable native mutation must remain inaccessible")
                assertTrue(detail.body.any { "Ускоряет передвижение" in plain(it.text) })
                export(detail, "buff-detail-unavailable")
                every { teams.buffEditingAvailable() } returns true
                every { teams.elevated(team, player.uniqueId) } returns true
                root.buttons.single { it.id.value == "buffs" }.onClick.handle(mockk())
                val editable = screens.last()
                export(editable, "buffs")
                editable.buttons.single { it.id.value == "buff_4" }.onClick.handle(mockk())
                val paid = screens.last()
                assertEquals("Сила I", plain(paid.externalTitle))
                assertEquals(listOf("configure"), paid.buttons.map { it.id.value })
                export(paid, "buff-detail")
                paid.buttons.single().onClick.handle(mockk())
                val confirmation = screens.last()
                assertEquals("arcjustteams.buff.confirm", confirmation.id)
                assertTrue(confirmation.body.any { "200" in plain(it.text) })
                export(confirmation, "buff-confirm")
                verify(exactly = 0) { teams.setBuff(any(), any(), any(), any(), any()) }
            }
        }
    }

    private fun raw(component: Component) = PlainTextComponentSerializer.plainText().serialize(component)
    private fun plain(component: Component) = raw(component).replace(Regex("\\p{Co}"), "")

    private fun advance(span: Component): Int {
        if (span.font()?.asString() != "arc:dialog_ui") return requireNotNull(DialogTextLayout.naturalWidth(span))
        return raw(span).codePoints().map { point ->
            when (point) {
                in 0xF9F00..0xF9F09 -> 1 shl (point - 0xF9F00)
                in 0xF9F10..0xF9F19 -> -(1 shl (point - 0xF9F10))
                0xF9050 -> 16
                0xF9051 -> 17
                0xF9053 -> 15
                else -> error("Unexpected UI glyph: $point")
            }
        }.sum()
    }

    /** Captures the production renderer output for the existing resource-pack preview tool. */
    private fun export(screen: PaperDialogScreen, name: String) {
        assertTrue(screen.columns * (screen.buttons.maxOfOrNull { it.width } ?: 0) + 2 * (screen.columns - 1) <= 320)
        (screen.buttons + requireNotNull(screen.exitButton)).forEach { button ->
            val icons = button.label.iterable(ComponentIteratorType.DEPTH_FIRST).count { it.font()?.asString() == "arc:dialog_button_icons" }
            assertEquals(if (button.id.value == "fill_end" || button.id.value.startsWith("bg_")) 0 else 1,
                icons, "$name / ${button.id.value} icon")
            if (icons == 1) {
                val parts = button.label.children()
                val start = parts.takeWhile { it.font() != null || plain(it).isEmpty() }.sumOf(::advance)
                assertEquals(32, start + 2, "$name / ${button.id.value} caption")
                assertEquals(button.width - 4, parts.sumOf(::advance), "$name / ${button.id.value} width")
            }
        }
        val legacy = LegacyComponentSerializer.builder().character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build()
        val data = YamlConfiguration()
        val glyphs = linkedMapOf<String, String>()
        fun text(path: String, component: Component) {
            data.set(path, legacy.serialize(component))
            fun collect(node: Component, inherited: String = "minecraft:default") {
                val font = node.font()?.asString() ?: inherited
                if (node is TextComponent) node.content().codePoints().forEach { point ->
                    if (Character.getType(point) == Character.PRIVATE_USE.toInt()) glyphs[String(Character.toChars(point))] = font
                }
                node.children().forEach { collect(it, font) }
            }
            collect(component)
        }
        text("name", screen.title)
        text("external_title", screen.externalTitle)
        data.set("columns", screen.columns)
        screen.body.forEachIndexed { index, body ->
            text("body.section$index.text", body.text)
            data.set("body.section$index.width", body.width)
        }
        screen.buttons.forEach { button ->
            text("buttons.${button.id.value}.text", button.label)
            text("buttons.${button.id.value}.tooltip", button.tooltip)
            data.set("buttons.${button.id.value}.width", button.width)
        }
        screen.exitButton?.let { button ->
            text("exit.text", button.label)
            text("exit.tooltip", button.tooltip)
            data.set("exit.width", button.width)
        }
        screen.inputs.forEach { input ->
            text("inputs.${input.id.value}.label", input.label)
            data.set("inputs.${input.id.value}.initial", input.initial)
            data.set("inputs.${input.id.value}.width", input.width)
        }
        data.set("glyphs", glyphs.map { (character, provider) -> mapOf("character" to character, "provider" to provider) })
        val path = Path.of("build/dialog-preview/$name.yml").toFile()
        path.parentFile.mkdirs()
        data.save(path)
    }
}
