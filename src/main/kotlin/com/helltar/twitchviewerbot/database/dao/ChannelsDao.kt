package com.helltar.twitchviewerbot.database.dao

import com.helltar.twitchviewerbot.database.Database.dbTransaction
import com.helltar.twitchviewerbot.database.tables.ChannelsTable
import com.helltar.twitchviewerbot.database.tables.UserChannelsTable
import com.helltar.twitchviewerbot.notifications.SeenStream
import com.helltar.twitchviewerbot.twitch.StreamInfo
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jetbrains.exposed.v1.core.Op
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

    private class Row(val id: Int, val login: String, val twitchId: String?)

    private val log = KotlinLogging.logger {}

    /** The id of the channel [login], added without a Twitch id when it is new. */
    suspend fun idFor(login: String): Int = dbTransaction {
        ChannelsTable.insertIgnore { it[this.login] = login }
        findByLogin(login)!!.id
    }

    /**
     * Records that [login] is the account [twitchId] now, and returns the channel's id. Follows a rename:
     * the account's row takes the new login, and an unconfirmed row that had the login is merged into it,
     * so the users who had either keep the channel.
     *
     * A row that has the login under another account is deleted, not handed over: its users followed that
     * account, not whoever took the name after it. Callers go through `identifyChannel`, which first moves
     * such an account to its current login, so what is deleted is an account Twitch no longer has.
     */
    suspend fun identify(login: String, twitchId: String): Int = dbTransaction {
        val byId = findByTwitchId(twitchId)
        var byLogin = findByLogin(login)

        if (byLogin != null && byLogin.twitchId != null && byLogin.twitchId != twitchId) {
            log.info { "$login moved from account ${byLogin!!.twitchId} to $twitchId, the old channel is deleted" }
            ChannelsTable.deleteWhere { ChannelsTable.id eq byLogin!!.id }
            byLogin = null
        }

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
                // unconfirmed here: a confirmed one is the same row or was deleted above
                if (byLogin != null && byLogin.id != byId.id)
                    merge(from = byLogin.id, into = byId.id)

                if (byId.login != login)
                    ChannelsTable.update({ ChannelsTable.id eq byId.id }) { it[this.login] = login }

                byId.id
            }
        }
    }

    /** The account the channel [login] is confirmed for, if it is. */
    suspend fun holderOf(login: String): String? = dbTransaction {
        findByLogin(login)?.twitchId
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
        findWhere { ChannelsTable.login eq login }

    private fun findByTwitchId(twitchId: String): Row? =
        findWhere { ChannelsTable.twitchId eq twitchId }

    private fun findWhere(condition: () -> Op<Boolean>): Row? =
        ChannelsTable
            .select(ChannelsTable.id, ChannelsTable.login, ChannelsTable.twitchId)
            .where(condition())
            .singleOrNull()
            ?.let { Row(it[ChannelsTable.id].value, it[ChannelsTable.login], it[ChannelsTable.twitchId]) }

    // the users of [from] get [into] instead, notifications on when they had them on for either. the rows are
    // locked, or a switch pressed between the copy and the deletion would be lost
    private fun JdbcTransaction.merge(from: Int, into: Int) {
        exec(
            """
            INSERT INTO user_channels (user_id, channel_id, notify, created_at)
            SELECT user_id, $into, notify, created_at FROM user_channels WHERE channel_id = $from FOR UPDATE
            ON CONFLICT (user_id, channel_id) DO UPDATE SET
                notify = user_channels.notify OR excluded.notify,
                created_at = LEAST(user_channels.created_at, excluded.created_at)
            """.trimIndent()
        )

        ChannelsTable.deleteWhere { ChannelsTable.id eq from }
    }
}

val channelsDao = ChannelsDao()
