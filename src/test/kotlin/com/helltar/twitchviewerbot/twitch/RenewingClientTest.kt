package com.helltar.twitchviewerbot.twitch

import com.github.twitch4j.common.exception.UnauthorizedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RenewingClientTest {

    private class Client(val number: Int) : AutoCloseable {
        var closed = false
            private set

        override fun close() {
            closed = true
        }
    }

    private val made = mutableListOf<Client>()
    private val client = RenewingClient { Client(made.size + 1).also { made += it } }

    private fun refused(): Nothing = throw RuntimeException("wrapped", UnauthorizedException())

    @Test
    fun `a refused token is renewed and the request repeated`() {
        assertEquals(2, client.ask { if (it.number == 1) refused() else it.number })
        assertEquals(listOf(true, false), made.map { it.closed })
        assertEquals(2, client.ask { it.number })
    }

    @Test
    fun `a token refused again is not renewed forever`() {
        assertFailsWith<RuntimeException> { client.ask { refused() } }
        assertEquals(2, made.size)
    }

    @Test
    fun `another failure leaves the client alone`() {
        assertFailsWith<IllegalStateException> { client.ask { error("twitch is down") } }
        assertEquals(1, made.size)
    }
}
