package com.helltar.twitchviewerbot.database.dao

import com.helltar.twitchviewerbot.database.Database.dbTransaction
import com.helltar.twitchviewerbot.database.tables.UserChannelsTable
import com.helltar.twitchviewerbot.database.tables.UsersTable
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.toSet
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.r2dbc.deleteWhere
import org.jetbrains.exposed.v1.r2dbc.insertIgnore
import org.jetbrains.exposed.v1.r2dbc.select
import org.jetbrains.exposed.v1.r2dbc.update

/** A user to tell that [channel] went live. */
data class Subscriber(val userId: Long, val languageCode: String?, val channel: String)

class UserChannelsDao {

    suspend fun add(userId: Long, channelName: String): Boolean = dbTransaction {
        UserChannelsTable
            .insertIgnore {
                it[this.userId] = userId
                it[this.channelName] = channelName
            }
            .insertedCount > 0
    }

    suspend fun delete(userId: Long, channelName: String): Boolean = dbTransaction {
        UserChannelsTable
            .deleteWhere {
                UserChannelsTable.userId eq userId and
                        (UserChannelsTable.channelName eq channelName)
            } > 0
    }

    suspend fun list(userId: Long): List<String> = dbTransaction {
        UserChannelsTable
            .select(UserChannelsTable.channelName)
            .where { UserChannelsTable.userId eq userId }
            .map { it[UserChannelsTable.channelName] }
            .toList()
    }

    suspend fun hasChannels(userId: Long): Boolean = dbTransaction {
        UserChannelsTable
            .select(UserChannelsTable.userId)
            .where { UserChannelsTable.userId eq userId }
            .empty()
            .not()
    }

    /** The user's channels that send a notification when they go live. */
    suspend fun notifying(userId: Long): Set<String> = dbTransaction {
        UserChannelsTable
            .select(UserChannelsTable.channelName)
            .where { UserChannelsTable.userId eq userId and (UserChannelsTable.notify eq true) }
            .map { it[UserChannelsTable.channelName] }
            .toSet()
    }

    suspend fun setNotify(userId: Long, channelName: String, enabled: Boolean): Boolean = dbTransaction {
        UserChannelsTable.update({ UserChannelsTable.userId eq userId and (UserChannelsTable.channelName eq channelName) }) {
            it[notify] = enabled
        } > 0
    }

    /**
     * Every channel somebody would be told about, each once however many users have it: notifications on,
     * and a private chat the bot can write to.
     */
    suspend fun watched(): List<String> = dbTransaction {
        (UserChannelsTable innerJoin UsersTable)
            .select(UserChannelsTable.channelName)
            .withDistinct()
            .where { notificationsReachable() }
            .map { it[UserChannelsTable.channelName] }
            .toList()
    }

    suspend fun subscribers(channels: Collection<String>): List<Subscriber> = dbTransaction {
        if (channels.isEmpty())
            return@dbTransaction emptyList()

        (UserChannelsTable innerJoin UsersTable)
            .select(UsersTable.userId, UsersTable.languageCode, UserChannelsTable.channelName)
            .where { notificationsReachable() and (UserChannelsTable.channelName inList channels) }
            .map { Subscriber(it[UsersTable.userId], it[UsersTable.languageCode], it[UserChannelsTable.channelName]) }
            .toList()
    }

    private fun notificationsReachable() =
        UserChannelsTable.notify eq true and (UsersTable.privateChatOpen eq true)
}

val userChannelsDao = UserChannelsDao()
