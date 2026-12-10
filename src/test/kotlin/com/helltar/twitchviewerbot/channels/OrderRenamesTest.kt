package com.helltar.twitchviewerbot.channels

import com.helltar.twitchviewerbot.twitch.TwitchUser
import kotlin.test.Test
import kotlin.test.assertEquals

class OrderRenamesTest {

    private fun order(known: Map<String, String>, vararg renamed: Pair<String, String>) =
        orderRenames(renamed.map { (id, login) -> TwitchUser(id, login) }, known).map { it.id }

    @Test
    fun `renames to free logins keep their order`() =
        assertEquals(listOf("1", "2"), order(mapOf("1" to "a", "2" to "b"), "1" to "x", "2" to "y"))

    @Test
    fun `an account taking a login waits for its holder to move`() =
        assertEquals(listOf("2", "1"), order(mapOf("1" to "a", "2" to "b"), "1" to "b", "2" to "c"))

    @Test
    fun `a chain moves from its end`() =
        assertEquals(
            listOf("3", "2", "1"),
            order(mapOf("1" to "a", "2" to "b", "3" to "c"), "1" to "b", "2" to "c", "3" to "d")
        )

    @Test
    fun `a holder that did not rename does not hold anything up`() =
        assertEquals(listOf("1"), order(mapOf("1" to "a", "2" to "b"), "1" to "b"))

    @Test
    fun `a cycle still goes through`() =
        assertEquals(setOf("1", "2"), order(mapOf("1" to "a", "2" to "b"), "1" to "b", "2" to "a").toSet())
}
