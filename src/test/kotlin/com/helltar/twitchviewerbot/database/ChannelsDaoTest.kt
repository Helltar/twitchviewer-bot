package com.helltar.twitchviewerbot.database

import com.helltar.twitchviewerbot.DatabaseConfig
import com.helltar.twitchviewerbot.channels.identifyChannel
import com.helltar.twitchviewerbot.database.dao.KnownChannel
import com.helltar.twitchviewerbot.database.dao.channelsDao
import com.helltar.twitchviewerbot.database.dao.userChannelsDao
import com.helltar.twitchviewerbot.twitch.TwitchUser
import kotlinx.coroutines.runBlocking
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class ChannelsDaoTest {

    private companion object {
        const val ANN = 1L
        const val BOB = 2L

        val config: DatabaseConfig by lazy { TestPostgres.createDatabase("channels") }
    }

    @BeforeTest
    fun reset() {
        Database.init(config)
        config.execute("TRUNCATE users, channels, user_channels", "INSERT INTO users (user_id, first_name) VALUES ($ANN, 'ann'), ($BOB, 'bob')")
    }

    private suspend fun follow(user: Long, channelId: Int, notify: Boolean = false) {
        userChannelsDao.add(user, channelId)
        config.execute("UPDATE user_channels SET notify = $notify WHERE user_id = $user AND channel_id = $channelId")
    }

    @Test
    fun `an unconfirmed channel is confirmed in place`() = runBlocking {
        val id = channelsDao.idFor("emiru")

        assertEquals(id, channelsDao.identify("emiru", "100"))
        assertEquals(listOf(KnownChannel("100", "emiru")), channelsDao.confirmed())
        assertEquals(emptyList(), channelsDao.unconfirmed())
    }

    @Test
    fun `a renamed account keeps its channel and its users`() = runBlocking {
        val id = channelsDao.identify("old", "100")
        follow(ANN, id, notify = true)

        assertEquals(id, channelsDao.identify("new", "100"))
        assertEquals(listOf("new"), userChannelsDao.list(ANN))
        assertEquals(setOf("new"), userChannelsDao.notifying(ANN))
    }

    @Test
    fun `a rename onto an unconfirmed login merges the two lists`() = runBlocking {
        val known = channelsDao.identify("old", "100")
        val unconfirmed = channelsDao.idFor("new")

        follow(ANN, known)
        follow(ANN, unconfirmed, notify = true)
        follow(BOB, unconfirmed)

        assertEquals(known, channelsDao.identify("new", "100"))
        assertEquals(listOf("new"), userChannelsDao.list(ANN))
        assertEquals(setOf("new"), userChannelsDao.notifying(ANN))
        assertEquals(listOf("new"), userChannelsDao.list(BOB))
        assertEquals(emptySet(), userChannelsDao.notifying(BOB))
        assertEquals(emptyList(), channelsDao.unconfirmed())
    }

    @Test
    fun `whoever takes a gone account's login does not get its users`() = runBlocking {
        val gone = channelsDao.identify("emiru", "100")
        follow(ANN, gone, notify = true)

        val taken = identifyChannel(TwitchUser("200", "emiru"), accountsByIds = { emptyList() })

        assertNotEquals(gone, taken)
        assertEquals(emptyList(), userChannelsDao.list(ANN))
        assertEquals(listOf(KnownChannel("200", "emiru")), channelsDao.confirmed())
    }

    @Test
    fun `an account that lost its login to another moves to its new one with its users`() = runBlocking {
        val holder = channelsDao.identify("emiru", "100")
        follow(ANN, holder, notify = true)

        identifyChannel(TwitchUser("200", "emiru"), accountsByIds = { listOf(TwitchUser("100", "emiru_old")) })

        assertEquals(setOf("emiru_old"), userChannelsDao.notifying(ANN))
        assertEquals(setOf(KnownChannel("100", "emiru_old"), KnownChannel("200", "emiru")), channelsDao.confirmed().toSet())
    }

    @Test
    fun `an account twitch still has under the login is not deleted for another`() = runBlocking {
        val holder = channelsDao.identify("emiru", "100")
        follow(ANN, holder)

        assertFailsWith<IllegalStateException> {
            identifyChannel(TwitchUser("200", "emiru"), accountsByIds = { listOf(TwitchUser("100", "emiru")) })
        }

        assertEquals(listOf("emiru"), userChannelsDao.list(ANN))
    }

    @Test
    fun `only channels in nobody's list are deleted as unused`() = runBlocking {
        follow(ANN, channelsDao.idFor("listed"))
        channelsDao.idFor("unused")

        assertEquals(1, channelsDao.deleteUnused())
        assertEquals(listOf("listed"), channelsDao.unconfirmed())
    }
}
