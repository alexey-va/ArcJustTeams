package ru.ruscrafting.justteams

import org.bukkit.plugin.ServicePriority
import ru.arc.paper.api.ArcNameplateClaim
import ru.arc.paper.testing.MockBukkitTestRuntime
import kotlin.test.Test
import kotlin.test.assertEquals

class TeamNameplateClaimTest {
    @Test
    fun `event ownership suppresses ordinary plates including provider startup and shutdown gaps`() {
        MockBukkitTestRuntime.open().use { paper ->
            val ordinary = paper.createSimplePlugin("ArcJustTeams")
            val target = paper.addPlayer("Target")
            fun owner() = nameplateOwner(ordinary, target.uniqueId)
            assertEquals(NameplateOwner.ORDINARY, owner())

            val events = paper.createSimplePlugin("ArcEvents")
            assertEquals(NameplateOwner.NATIVE, owner(), "Enabled event generation has no provider yet")
            var participates = false
            val claim = ArcNameplateClaim { participates && it == target.uniqueId }
            paper.server.servicesManager.register(ArcNameplateClaim::class.java, claim, events, ServicePriority.Normal)
            assertEquals(NameplateOwner.ORDINARY, owner())

            participates = true
            assertEquals(NameplateOwner.NATIVE, owner())
            participates = false
            assertEquals(NameplateOwner.ORDINARY, owner())

            paper.server.servicesManager.unregister(ArcNameplateClaim::class.java, claim)
            assertEquals(NameplateOwner.NATIVE, owner(), "A retiring event generation still owns the gap")
            paper.server.pluginManager.disablePlugin(events)
            assertEquals(NameplateOwner.ORDINARY, owner())
        }
    }

    @Test
    fun `any other registered exclusive mode can hide a target`() {
        MockBukkitTestRuntime.open().use { paper ->
            val ordinary = paper.createSimplePlugin("ArcJustTeams")
            val mode = paper.createSimplePlugin("DuelTest")
            val claimed = paper.addPlayer("Claimed")
            val unrelated = paper.addPlayer("Unrelated")
            val claim = ArcNameplateClaim { it == claimed.uniqueId }
            paper.server.servicesManager.register(ArcNameplateClaim::class.java, claim, mode, ServicePriority.Normal)
            assertEquals(NameplateOwner.NATIVE, nameplateOwner(ordinary, claimed.uniqueId))
            assertEquals(NameplateOwner.ORDINARY, nameplateOwner(ordinary, unrelated.uniqueId))
        }
    }
}
