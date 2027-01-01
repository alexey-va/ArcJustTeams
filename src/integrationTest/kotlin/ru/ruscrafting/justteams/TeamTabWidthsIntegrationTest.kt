package ru.ruscrafting.justteams

import ru.arc.paper.api.ArcRedisService
import ru.arc.paper.api.ArcRedisSettings
import ru.arc.paper.redis.PaperRedisClient
import ru.arc.paper.redis.PaperRedisServiceProvider
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.testing.containers.RedisTestService
import kotlin.test.Test
import kotlin.test.assertEquals

class TeamTabWidthsIntegrationTest {
    @Test
    fun `the shared Paper transport propagates growth and shrinkage both ways`() {
        RedisTestService.start().use { redis ->
            MockBukkitTestRuntime.open().use { paper ->
                val host = paper.createSimplePlugin("ArcHost")
                PaperRedisServiceProvider(host).use { provider ->
                    val service = checkNotNull(host.server.servicesManager.load(ArcRedisService::class.java))
                    val settings = ArcRedisSettings(redis.endpoint.host, redis.endpoint.port, null, null)
                    fun open(origin: String): TeamTabWidths {
                        provider.configurePrimary(settings, origin)
                        val client = PaperRedisClient.openPrimary(service, "ArcJustTeams")
                        return TeamTabWidths(client).also { client.init() }
                    }
                    open("spawn").use { spawn ->
                        open("survival").use { survival ->
                            align(spawn, 121, survival, 150)
                            align(spawn, 121, survival, 0)
                        }
                    }
                    assertEquals(0, service.diagnostics().activeLeases)
                }
            }
        }
    }

    private fun align(spawn: TeamTabWidths, first: Int, survival: TeamTabWidths, second: Int) {
        val deadline = System.nanoTime() + 6_000_000_000L
        val expected = maxOf(first, second)
        do {
            val a = spawn.update(first)
            val b = survival.update(second)
            if (a == expected && b == expected) return
            Thread.sleep(50)
        } while (System.nanoTime() < deadline)
        error("TAB widths did not converge to $expected")
    }
}
