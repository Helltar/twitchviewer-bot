package com.helltar.twitchviewerbot.database.dao

import com.helltar.twitchviewerbot.database.Database.dbTransaction
import com.helltar.twitchviewerbot.database.tables.ChannelsTable
import com.helltar.twitchviewerbot.database.tables.UserChannelsTable
import com.helltar.twitchviewerbot.database.tables.UsersTable
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.update

/** A user to tell that [channel] went live. */
data class Subscriber(val userId: Long, val languageCode: String?, val channel: String)

/** The users' lists. Channels go by their login, see [ChannelsDao] for where the logins live. */
class UserChannelsDao {

    private val listed = UserChannelsTable innerJoin ChannelsTable

    suspend fun add(userId: Long, channelId: Int): Boolean = dbTransaction {
        UserChannelsTable
            .insertIgnore {
                it[this.userId] = userId
                it[this.channelId] = channelId
            }
            .insertedCount > 0
    }

    suspend fun delete(userId: Long, login: String): Boolean = dbTransaction {
        UserChannelsTable.deleteWhere { UserChannelsTable.userId eq userId and channelIs(login) } > 0
    }

    /** The user's channels, alphabetically. */
    suspend fun list(userId: Long): List<String> = dbTransaction {
        listed
            .select(ChannelsTable.login)
            .where { UserChannelsTable.userId eq userId }
            .orderBy(ChannelsTable.login to SortOrder.ASC)
            .map { it[ChannelsTable.login] }
    }

    suspend fun count(userId: Long): Long = dbTransaction {
        UserChannelsTable.select(UserChannelsTable.userId).where { UserChannelsTable.userId eq userId }.count()
    }

    suspend fun hasChannels(userId: Long): Boolean =
        count(userId) > 0

    /** The user's channels that send a notification when they go live. */
    suspend fun notifying(userId: Long): Set<String> = dbTransaction {
        listed
            .select(ChannelsTable.login)
            .where { UserChannelsTable.userId eq userId and (UserChannelsTable.notify eq true) }
            .map { it[ChannelsTable.login] }
            .toSet()
    }

    suspend fun setNotify(userId: Long, login: String, enabled: Boolean): Boolean = dbTransaction {
        UserChannelsTable.update({ UserChannelsTable.userId eq userId and channelIs(login) }) {
            it[notify] = enabled
        } > 0
    }

    /**
     * Every channel somebody would be told about, each once however many users have it: notifications on,
     * and a private chat the bot can write to.
     */
    suspend fun watched(): List<String> = dbTransaction {
        (listed innerJoin UsersTable)
            .select(ChannelsTable.login)
            .withDistinct()
            .where { notificationsReachable() }
            .map { it[ChannelsTable.login] }
    }

    suspend fun subscribers(logins: Collection<String>): List<Subscriber> = dbTransaction {
        if (logins.isEmpty())
            return@dbTransaction emptyList()

        (listed innerJoin UsersTable)
            .select(UsersTable.userId, UsersTable.languageCode, ChannelsTable.login)
            .where { notificationsReachable() and (ChannelsTable.login inList logins) }
            .map { Subscriber(it[UsersTable.userId], it[UsersTable.languageCode], it[ChannelsTable.login]) }
    }

    private fun channelIs(login: String) =
        UserChannelsTable.channelId inSubQuery ChannelsTable.select(ChannelsTable.id).where { ChannelsTable.login eq login }

    private fun notificationsReachable() =
        UserChannelsTable.notify eq true and (UsersTable.privateChatOpen eq true)
}

val userChannelsDao = UserChannelsDao()
