package ru.ruscrafting.justteams

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import io.papermc.paper.connection.PlayerGameConnection
import io.papermc.paper.event.player.PlayerCustomClickEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import ru.arc.core.BukkitTaskScheduler
import ru.arc.core.LifecycleTaskScope
import ru.arc.paper.menu.PaperDialogActionId
import ru.arc.paper.menu.PaperDialogButton
import ru.arc.paper.menu.PaperDialogRuntime
import ru.arc.paper.menu.PaperDialogScreen
import ru.arc.paper.testing.MockBukkitTestRuntime

class DialogVisitGenerationRuntimeTest {
    @Test
    fun `fresh exit callback dismisses pending work after consumed action`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = spyk(paper.addPlayer("DialogGenerationTester"))
            every { player.closeDialog() } just Runs
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            val generation = DialogVisitGeneration()
            lateinit var registration: Any
            var renders = 0
            var pending: (() -> Unit)? = null
            var pendingButtons = -1

            val runtime = runtimeWithPresenter(paper.createSimplePlugin("DialogGeneration")) { screen, registered ->
                renders++
                registration = registered
                assertEquals("pending", screen.id)
                if (renders == 2) pendingButtons = screen.buttons.size
            }
            runtime.use { runtime ->
                fun render(pendingScreen: Boolean = false) {
                    generation.advance()
                    runtime.openInFlow(player, PaperDialogScreen(
                        id = "pending", title = Component.text("Pending"),
                        buttons = if (pendingScreen) emptyList() else listOf(
                            PaperDialogButton(PaperDialogActionId.of("wait"), Component.text("Wait")) {
                                render(pendingScreen = true)
                                val token = generation.current()
                                pending = { generation.ifCurrent(token) { render() } }
                            },
                        ),
                        exitButton = PaperDialogButton(PaperDialogActionId.of("close"), Component.text("Close")) {},
                    ), null, generation::invalidate, false)
                }

                fun click(id: String) {
                    runtime.onCustomClick(mockk<PlayerCustomClickEvent> {
                        every { commonConnection } returns connection
                        every { identifier } returns Key.key(registrationKey(registration, id))
                        every { dialogResponseView } returns null
                    })
                }

                runtime.beginFlow(player)
                render()
                click("wait")
                assertEquals(2, renders)
                assertEquals(0, pendingButtons)

                click("close")
                pending!!.invoke()
                assertEquals(2, renders)
            }
        }
    }

    @Test
    fun `team create publishes a pending footer and stale task cannot reopen after back`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = spyk(paper.addPlayer("TeamDialogsTester"))
            every { player.closeDialog() } just Runs
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            val plugin = paper.createSimplePlugin("TeamDialogsIntegration")
            val screens = mutableListOf<PaperDialogScreen>()
            lateinit var registration: Any
            val presenterRuntime = runtimeWithPresenter(plugin) { screen, registered ->
                screens += screen
                registration = registered
            }
            val texts = mockk<Texts>()
            every { texts.get(any(), any(), any()) } answers { Component.text(secondArg<String>()) }
            val teams = mockk<JustTeamsGateway>()
            every { teams.team(any()) } returns null
            every { teams.create(any(), any(), any()) } returns null
            val tasks = LifecycleTaskScope(BukkitTaskScheduler(plugin))
            val dialogs = TeamDialogs(
                runtime = presenterRuntime,
                texts = texts,
                teams = teams,
                lands = null,
                landReconciler = null,
                tasks = tasks,
                minimumDungeonMembers = 2,
                dungeonParties = mockk(relaxed = true),
                nativeWork = ru.arc.core.BudgetedTaskQueue(tasks),
                worker = mockk(relaxed = true),
            )

            fun click(id: String) {
                presenterRuntime.onCustomClick(mockk<PlayerCustomClickEvent> {
                    every { commonConnection } returns connection
                    every { identifier } returns Key.key(registrationKey(registration, id, "teamdialogsintegration"))
                    every { dialogResponseView } returns null
                })
            }

            presenterRuntime.use {
                tasks.use {
                    dialogs.begin(player)
                    click("create")
                    click("create_submit")
                    assertEquals("arcjustteams.create", screens.last().id)
                    assertEquals(0, screens.last().buttons.size)
                    click("back")
                    verify(exactly = 0) { player.closeDialog() }
                    val beforeTicks = screens.size
                    paper.performTicks(20)
                    assertEquals(beforeTicks, screens.size)
                    assertEquals("arcjustteams.root", screens.last().id)
                }
            }
        }
    }

    @Test
    fun `main returns through clan creation while direct clans closes the flow`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = spyk(paper.addPlayer("ClanVisitor"))
            every { player.isOnline } returns true
            every { player.closeDialog() } just Runs
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            val plugin = paper.createSimplePlugin("ClanVisit")
            plugin.saveDefaultConfig()
            var membership: TeamSnapshot? = null
            val teams = mockk<JustTeamsGateway>()
            every { teams.team(player.uniqueId) } answers { membership }
            every { teams.create(player, any(), any()) } returns null
            val screens = mutableListOf<PaperDialogScreen>()
            lateinit var registration: Any
            val capture: (PaperDialogScreen, Any) -> Unit = { screen, registered ->
                screens += screen
                registration = registered
            }
            val main = runtimeWithPresenter(paper.createSimplePlugin("MainMenu"), capture)
            val clans = runtimeWithPresenter(plugin, capture)
            fun click(id: String, runtime: PaperDialogRuntime = clans) {
                val namespace = if (runtime == clans) "clanvisit" else "mainmenu"
                runtime.onCustomClick(mockk<PlayerCustomClickEvent> {
                    every { commonConnection } returns connection
                    every { identifier } returns Key.key(registrationKey(registration, id, namespace))
                    every { dialogResponseView } returns null
                })
            }
            main.use {
                clans.use {
                    LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                        var closePreference = false
                        val dialogs = TeamDialogs(clans, Texts(plugin), teams, null, null, tasks, 2,
                            mockk(relaxed = true), ru.arc.core.BudgetedTaskQueue(tasks), mockk(relaxed = true),
                            escapeCloses = { closePreference })
                        main.openRoot(player, PaperDialogScreen(
                            id = "help.root", title = Component.text("Главное меню"),
                            buttons = listOf(PaperDialogButton(PaperDialogActionId.of("teams"), Component.text("Кланы")) {
                                dialogs.begin(player)
                            }),
                        ))
                        assertEquals("help.root", screens.single().id)
                        repeat(3) {
                            membership = null
                            click("teams", main)
                            val entry = screens.last()
                            assertEquals("arcjustteams.root", entry.id)
                            assertEquals("back", entry.exitButton?.id?.value)
                            click("create")
                            click("back")
                            assertEquals(entry.id, screens.last().id)
                            click("create")
                            click("create_submit")
                            membership = mockk(relaxed = true)
                            paper.performTicks(20)
                            assertEquals(entry.id, screens.last().id)
                            assertEquals("members", screens.last().buttons.first().id.value)
                            click("back")
                            assertEquals("help.root", screens.last().id)
                        }
                        verify(exactly = 0) { player.closeDialog() }
                        closePreference = true
                        membership = null
                        click("teams", main)
                        assertEquals("close", screens.last().exitButton?.id?.value)
                        click("create")
                        assertEquals("back", screens.last().exitButton?.id?.value)
                        click("back")
                        assertEquals("arcjustteams.root", screens.last().id)
                        assertEquals("close", screens.last().exitButton?.id?.value)
                        click("close")
                        verify(exactly = 1) { player.closeDialog() }
                        closePreference = false
                        dialogs.begin(player)
                        assertEquals("close", screens.last().exitButton?.id?.value)
                        click("close")
                        verify(exactly = 2) { player.closeDialog() }
                    }
                }
            }
        }
    }

    @Test
    fun `async applications keep the explicit members parent when the hub prefers close`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = spyk(paper.addPlayer("Leader"))
            every { player.isOnline } returns true
            every { player.closeDialog() } just Runs
            val plugin = paper.createSimplePlugin("ClanInbox")
            plugin.saveDefaultConfig()
            val team = TeamSnapshot(Any(), 4, "RiverWatch", "RIV", "", player.uniqueId,
                1, 0, 0.0, 1, 1, setOf(player.uniqueId), emptySet(),
                0, false, false, false, false, emptyList(), emptyList(), emptyList(), emptySet())
            val teams = mockk<JustTeamsGateway>()
            every { teams.team(player.uniqueId) } returns team
            every { teams.teamFor(player.uniqueId) } returns team.raw
            every { teams.elevated(team, player.uniqueId) } returns true
            every { teams.membersAsync(team.raw) } returns CompletableFuture.completedFuture(listOf(
                TeamMemberSnapshot(player.uniqueId, "Leader", "owner", true)))
            every { teams.joinRequestsAsync(team) } returns CompletableFuture.completedFuture(listOf(
                TeamJoinRequestSnapshot(java.util.UUID.randomUUID(), "Applicant")))
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            lateinit var screen: PaperDialogScreen
            lateinit var registration: Any
            val visits = mutableListOf<String>()
            runtimeWithPresenter(plugin) { page, registered ->
                screen = page
                registration = registered
                visits += page.id + page.buttons.map { it.id.value }
            }.use { runtime ->
                fun click(id: String) {
                    runtime.onCustomClick(mockk<PlayerCustomClickEvent> {
                        every { commonConnection } returns connection
                        every { identifier } returns Key.key(registrationKey(registration, id, "claninbox"))
                        every { dialogResponseView } returns null
                    })
                }
                LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                    ru.arc.core.BoundedAsyncExecutor("inbox-test").use { worker ->
                        val dialogs = TeamDialogs(runtime, Texts(plugin), teams, null, null, tasks, 2,
                            mockk(relaxed = true), ru.arc.core.BudgetedTaskQueue(tasks), worker, escapeCloses = { true })
                        dialogs.begin(player)
                        click("members")
                        paper.performTicks(2)
                        assertTrue(screen.buttons.any { it.id.value == "requests" }, visits.toString())
                        click("requests")
                        assertEquals("arcjustteams.requests", screen.id, visits.toString())
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                        while (screen.buttons.none { it.id.value == "request_0" } && System.nanoTime() < deadline) {
                            paper.performTicks(1)
                            Thread.sleep(1)
                        }
                        assertTrue(screen.buttons.any { it.id.value == "request_0" }, visits.toString())
                        assertEquals("back", screen.exitButton?.id?.value)
                        click("back")
                        paper.performTicks(2)
                        assertEquals("arcjustteams.members", screen.id)
                        click("back")
                        assertEquals("arcjustteams.root", screen.id)
                        assertEquals("close", screen.exitButton?.id?.value)
                        verify(exactly = 0) { player.closeDialog() }
                    }
                }
            }
        }
    }

    @Test
    fun `verified arrivals and the quest fallback can open again after close`() {
        MockBukkitTestRuntime.open().use { paper ->
            val player = spyk(paper.addPlayer("TeamArrival"))
            val playerId = player.uniqueId
            every { player.closeDialog() } just Runs
            every { player.isOnline } returns true
            val connection = mockk<PlayerGameConnection> { every { this@mockk.player } returns player }
            val plugin = paper.createSimplePlugin("TeamArrivalTest")
            val screens = mutableListOf<PaperDialogScreen>()
            lateinit var registration: Any
            val runtime = runtimeWithPresenter(plugin) { screen, registered ->
                screens += screen
                registration = registered
            }
            val texts = mockk<Texts>()
            every { texts.get(any(), any(), any()) } answers { Component.text(secondArg<String>()) }
            val team = mockk<TeamSnapshot>(relaxed = true)
            val teams = mockk<JustTeamsGateway> {
                every { team(playerId) } returns team
                every { elevated(team, playerId) } returns true
            }
            val dungeonParties = mockk<DungeonPartyCoordinator>()
            lateinit var preparationFailed: () -> Unit
            every { dungeonParties.gather(player, team, any()) } answers {
                preparationFailed = thirdArg<() -> Unit>()
                true
            }

            fun click(id: String) {
                runtime.onCustomClick(mockk<PlayerCustomClickEvent> {
                    every { commonConnection } returns connection
                    every { identifier } returns Key.key(registrationKey(registration, id, "teamarrivaltest"))
                    every { dialogResponseView } returns null
                })
            }

            runtime.use {
                LifecycleTaskScope(BukkitTaskScheduler(plugin)).use { tasks ->
                    val dialogs = TeamDialogs(runtime, texts, teams, null, null, tasks, 2, dungeonParties,
                        ru.arc.core.BudgetedTaskQueue(tasks), mockk(relaxed = true))
                    dialogs.begin(player)
                    assertEquals("arcjustteams.root", screens.lastOrNull()?.id)
                    click("quests")
                    assertEquals("arcjustteams.quests", screens.last().id)
                    click("back")
                    assertEquals("arcjustteams.root", screens.last().id)

                    click("dungeons")
                    click("gather")
                    assertEquals("arcjustteams.dungeons", screens.last().id)
                    val beforeFailure = screens.size
                    preparationFailed()
                    assertEquals(beforeFailure + 1, screens.size)

                    click("gather")
                    runtime.close(player)
                    val beforeArrival = screens.size

                    dialogs.showDungeonPartyArrival(player, DungeonPartyResult(listOf(playerId), 0))
                    assertEquals(beforeArrival + 1, screens.size)
                    assertEquals("arcjustteams.dungeons", screens.last().id)
                    preparationFailed()
                    assertEquals(beforeArrival + 1, screens.size)
                    runtime.close(player)

                    repeat(2) {
                        val beforeQuests = screens.size
                        dialogs.openQuests(player)
                        assertEquals(beforeQuests + 1, screens.size)
                        assertEquals("arcjustteams.quests", screens.last().id)
                        assertEquals("close", screens.last().exitButton?.id?.value)
                        click("close")
                    }
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun runtimeWithPresenter(
        plugin: org.bukkit.plugin.Plugin,
        onPresent: (PaperDialogScreen, Any) -> Unit,
    ): PaperDialogRuntime {
        val presenter = object : Function3<Any, Any, Any, Unit> {
            override fun invoke(first: Any, screen: Any, registration: Any) {
                onPresent(screen as PaperDialogScreen, registration)
            }
        }
        val constructor = PaperDialogRuntime::class.java.declaredConstructors
            .single { it.parameterTypes.size == 2 }
            .also { it.isAccessible = true }
        return constructor.newInstance(plugin, presenter) as PaperDialogRuntime
    }

    private fun registrationKey(registration: Any, id: String, namespace: String = "dialoggeneration"): String =
        "$namespace:dialog/${registration.javaClass.getMethod("getNonce").invoke(registration)}/$id"
}
