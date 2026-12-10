package com.helltar.twitchviewerbot.database.dao

import com.helltar.twitchviewerbot.database.Database.dbTransaction
import com.helltar.twitchviewerbot.database.tables.ChannelsTable
import com.helltar.twitchviewerbot.database.tables.UserChannelsTable
import com.helltar.twitchviewerbot.notifications.SeenStream
import com.helltar.twitchviewerbot.twitch.StreamInfo
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.notInSubQuery
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant
import java.time.ZoneOffset

/** A channel Twitch has confirmed: its account id and the login it had when last asked. */
data class KnownChannel(val twitchId: String, val login: String)

class ChannelsDao {

    private class Row(val id: Int, val login: String)

    /** The id of the channel [login], added without a Twitch id when it is new. */
    suspend fun idFor(login: String): Int = dbTransaction {
        ChannelsTable.insertIgnore { it[this.login] = login }
        findByLogin(login)!!.id
    }

    /**
     * Records that [login] is the account [twitchId] now, and returns the channel's id. Follows a rename:
     * the account's row takes the new login, and a row that had the login before, unconfirmed or another
     * account's, is merged into it, so the users who had either keep the channel.
     */
    suspend fun identify(login: String, twitchId: String): Int = dbTransaction {
        val byId = findByTwitchId(twitchId)
        val byLogin = findByLogin(login)

        when {
            byId == null && byLogin == null ->
                ChannelsTable.insertAndGetId {
                    it[this.login] = login
                    it[this.twitchId] = twitchId
                }.value

            byId == null -> {
                ChannelsTable.update({ ChannelsTable.id eq byLogin!!.id }) { it[this.twitchId] = twitchId }
                byLogin!!.id
            }

            else -> {
                if (byLogin != null && byLogin.id != byId.id)
                    merge(from = byLogin.id, into = byId.id)

                if (byId.login != login)
                    ChannelsTable.update({ ChannelsTable.id eq byId.id }) { it[this.login] = login }

                byId.id
            }
        }
    }

    /** Logins Twitch has not confirmed yet. */
    suspend fun unconfirmed(): List<String> = dbTransaction {
        ChannelsTable
            .select(ChannelsTable.login)
            .where { ChannelsTable.twitchId.isNull() }
            .map { it[ChannelsTable.login] }
    }

    suspend fun confirmed(): List<KnownChannel> = dbTransaction {
        ChannelsTable
            .select(ChannelsTable.twitchId, ChannelsTable.login)
            .where { ChannelsTable.twitchId.isNotNull() }
            .map { KnownChannel(it[ChannelsTable.twitchId]!!, it[ChannelsTable.login]) }
    }

    /** Channels nobody has in a list any more. */
    suspend fun deleteUnused(): Int = dbTransaction {
        ChannelsTable.deleteWhere { ChannelsTable.id notInSubQuery UserChannelsTable.select(UserChannelsTable.channelId) }
    }

    suspend fun seenStreams(logins: Collection<String>): Map<String, SeenStream> = dbTransaction {
        if (logins.isEmpty())
            return@dbTransaction emptyMap()

        ChannelsTable
            .selectAll()
            .where { ChannelsTable.login inList logins }
            .mapNotNull { row ->
                val streamId = row[ChannelsTable.streamId] ?: return@mapNotNull null
                val lastSeen = row[ChannelsTable.lastSeenLiveAt] ?: return@mapNotNull null
                row[ChannelsTable.login] to SeenStream(streamId, lastSeen.toInstant())
            }
            .toMap()
    }

    suspend fun markLive(streams: List<StreamInfo>, now: Instant) = dbTransaction {
        val seenAt = now.atOffset(ZoneOffset.UTC)

        streams.forEach { stream ->
            ChannelsTable.update({ ChannelsTable.login eq stream.login.lowercase() }) {
                it[streamId] = stream.id
                it[lastSeenLiveAt] = seenAt
            }
        }
    }

    private fun findByLogin(login: String): Row? =
        ChannelsTable
            .select(ChannelsTable.id, ChannelsTable.login)
            .where { ChannelsTable.login eq login }
            .singleOrNull()
            ?.let { Row(it[ChannelsTable.id].value, it[ChannelsTable.login]) }

    private fun findByTwitchId(twitchId: String): Row? =
        ChannelsTable
            .select(ChannelsTable.id, ChannelsTable.login)
            .where { ChannelsTable.twitchId eq twitchId }
            .singleOrNull()
            ?.let { Row(it[ChannelsTable.id].value, it[ChannelsTable.login]) }

    // the users of [from] get [into] instead, notifications on when they had them on for either
    private fun JdbcTransaction.merge(from: Int, into: Int) {
        exec(
            """
            INSERT INTO user_channels (user_id, channel_id, notify, created_at)
            SELECT user_id, $into, notify, created_at FROM user_channels WHERE channel_id = $from
            ON CONFLICT (user_id, channel_id) DO UPDATE SET
                notify = user_channels.notify OR excluded.notify,
                created_at = LEAST(user_channels.created_at, excluded.created_at)
            """.trimIndent()
        )

        ChannelsTable.deleteWhere { ChannelsTable.id eq from }
    }
}

val channelsDao = ChannelsDao()
