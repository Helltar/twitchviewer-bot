package com.helltar.twitchviewerbot.media

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipSlotsTest {

    private val total = Semaphore(3)
    private val slots = ClipSlots(total)

    private fun ClipSlots.tickets(vararg keys: String) =
        assertNotNull(claim(keys.toList())).values.toList()

    @Test
    fun `a clip already claimed is not claimed twice`() {
        slots.tickets("a", "b")
        assertEquals(setOf("c"), slots.claim(listOf("b", "c", "c"))?.keys)
    }

    @Test
    fun `closing a ticket lets its clip be claimed again`() {
        slots.tickets("a").single().close()
        assertEquals(setOf("a"), slots.claim(listOf("a"))?.keys)
    }

    @Test
    fun `a request past the queue limit claims nothing`() {
        slots.tickets(*Array(ClipSlots.MAX_PENDING - 1) { "$it" })

        assertNull(slots.claim(listOf("x", "y")))
        assertEquals(setOf("x"), slots.claim(listOf("x"))?.keys)
    }

    @Test
    fun `a user records three clips at a time however many slots there are`() {
        val roomy = ClipSlots(Semaphore(10))
        assertEquals(listOf(true, true, true, false), roomy.tickets("a", "b", "c", "d").map { it.tryTakeSlot() })
    }

    @Test
    fun `all users share the total`() {
        slots.tickets("a", "b").forEach { assertTrue(it.tryTakeSlot()) }

        val others = ClipSlots(total).tickets("a", "b")
        assertEquals(listOf(true, false), others.map { it.tryTakeSlot() })
    }

    @Test
    fun `a try the total refuses gives the user's own slot back`() {
        val busy = Semaphore(3, acquiredPermits = 3)
        val waiting = ClipSlots(busy)

        waiting.tickets("a", "b", "c", "d").forEach { assertFalse(it.tryTakeSlot()) }
        repeat(3) { busy.release() }

        assertEquals(3, waiting.tickets("e", "f", "g", "h").count { it.tryTakeSlot() })
    }

    @Test
    fun `closing twice frees one slot`() {
        val ticket = slots.tickets("a").single()
        ticket.tryTakeSlot()

        ticket.close()
        ticket.close()

        assertEquals(3, total.availablePermits)
    }

    @Test
    fun `a canceled wait takes no slot, whichever of the two it waited for`() = runBlocking {
        val (first, second, third, ownLimit) = slots.tickets("a", "b", "c", "d")
        val recording = listOf(first, second, third).onEach { it.tryTakeSlot() }
        val sharedLimit = ClipSlots(total).tickets("a").single()

        val waits = listOf(ownLimit, sharedLimit).map { launch(start = CoroutineStart.UNDISPATCHED) { it.awaitSlot() } }
        waits.forEach { it.cancelAndJoin() }
        listOf(ownLimit, sharedLimit).forEach { it.close() }
        recording.forEach { it.close() }

        assertEquals(3, total.availablePermits)
        assertEquals(3, slots.tickets("e", "f", "g").count { it.tryTakeSlot() })
    }

    @Test
    fun `another user's clip goes before the rest of a long queue`() = runBlocking {
        val tickets = slots.tickets("a", "b", "c", "d", "e")
        val recording = tickets.take(3).onEach { it.tryTakeSlot() }
        val order = mutableListOf<String>()

        fun wait(name: String, ticket: ClipSlots.Ticket) =
            launch(start = CoroutineStart.UNDISPATCHED) {
                ticket.awaitSlot()
                order += name
            }

        val waits =
            listOf(
                wait("same user", tickets[3]),
                wait("same user", tickets[4]),
                wait("other user", ClipSlots(total).tickets("a").single())
            )

        recording.forEach { it.close() }
        withTimeout(5_000) { waits.joinAll() }

        assertEquals(listOf("other user", "same user", "same user"), order)
    }
}
