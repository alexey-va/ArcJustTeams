package ru.ruscrafting.justteams

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import ru.arc.redis.ChannelListener
import ru.arc.redis.RedisOperations
import kotlin.test.Test
import kotlin.test.assertEquals

class TeamTabWidthsTest {
    @Test
    fun `two servers align then shrink without echoing a stale maximum`() {
        var time = 0L
        val channel = "arc.clan_tab_width"
        val listeners = mutableListOf<ChannelListener>()
        fun server(origin: String): RedisOperations {
            val redis = mockk<RedisOperations>(relaxUnitFun = true)
            every { redis.registerChannelUnique(channel, capture(listeners)) } returns Unit
            every { redis.publish(channel, any()) } answers {
                listeners.forEach { it.consume(channel, secondArg(), origin) }
            }
            return redis
        }
        val first = server("spawn")
        val second = server("survival")
        TeamTabWidths(first) { time }.use { spawn ->
            TeamTabWidths(second) { time }.use { survival ->
                assertEquals(121, spawn.update(121))
                assertEquals(150, survival.update(150))
                assertEquals(150, spawn.update(121))
                assertEquals(121, survival.update(0))
                assertEquals(121, spawn.update(121))
                assertEquals(0, spawn.update(0))
                survival.update(150)
                val payload = mutableListOf<String>()
                verify { second.publish(channel, capture(payload)) }
                listeners.first().consume(channel, payload.last().replaceAfter(':', "999"), "survival")
                listeners.first().consume(channel, payload.last().replaceAfter(':', "200"), "unrelated")
                assertEquals(150, spawn.update(121))
            }
            time += 3_000_000_000L
            assertEquals(121, spawn.update(121))
        }
        verify(exactly = 1) { first.unregisterChannel(channel, listeners.first()) }
        verify(exactly = 1) { second.close() }
    }
}
