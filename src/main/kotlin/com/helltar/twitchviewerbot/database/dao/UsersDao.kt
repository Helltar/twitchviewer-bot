package com.helltar.twitchviewerbot.database.dao

import com.helltar.twitchviewerbot.database.Database.dbTransaction
import com.helltar.twitchviewerbot.database.tables.UsersTable
import com.helltar.twitchviewerbot.database.tables.UsersTable.clipDuration
import com.helltar.twitchviewerbot.database.tables.UsersTable.firstName
import com.helltar.twitchviewerbot.database.tables.UsersTable.languageCode
import com.helltar.twitchviewerbot.database.tables.UsersTable.privateChatOpen
import com.helltar.twitchviewerbot.database.tables.UsersTable.updatedAt
import com.helltar.twitchviewerbot.database.tables.UsersTable.username
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import org.telegram.telegrambots.meta.api.objects.User
import java.time.OffsetDateTime
import java.time.ZoneOffset

class UsersDao {

    /** Records [user]; [privateChat] says the update came from the user's private chat with the bot. */
    suspend fun upsert(user: User, privateChat: Boolean) = dbTransaction {
        UsersTable
            .upsert(
                onUpdate = {
                    it[firstName] = user.firstName
                    it[username] = user.userName
                    it[languageCode] = user.languageCode
                    it[updatedAt] = now()

                    // a message from a group says nothing about the private chat, so it leaves the flag alone
                    if (privateChat)
                        it[privateChatOpen] = true
                })
            {
                it[userId] = user.id
                it[firstName] = user.firstName
                it[username] = user.userName
                it[languageCode] = user.languageCode
                it[privateChatOpen] = privateChat
            }
    }

    suspend fun isPrivateChatOpen(userId: Long): Boolean = dbTransaction {
        UsersTable
            .select(privateChatOpen)
            .where { UsersTable.userId eq userId }
            .singleOrNull()?.get(privateChatOpen) ?: false
    }

    suspend fun setPrivateChatOpen(userId: Long, open: Boolean) = dbTransaction {
        UsersTable.update({ UsersTable.userId eq userId }) {
            it[privateChatOpen] = open
        }
    }

    suspend fun languageCode(userId: Long): String? = dbTransaction {
        UsersTable
            .select(languageCode)
            .where { UsersTable.userId eq userId }
            .singleOrNull()?.get(languageCode)
    }

    suspend fun clipDuration(userId: Long): Int = dbTransaction {
        UsersTable
            .select(clipDuration)
            .where { UsersTable.userId eq userId }
            .singleOrNull()?.get(clipDuration) ?: 30
    }

    suspend fun setClipDuration(userId: Long, duration: Int) = dbTransaction {
        UsersTable.update({ UsersTable.userId eq userId }) {
            it[clipDuration] = duration
            it[updatedAt] = now()
        }
    }

    private fun now() =
        OffsetDateTime.now(ZoneOffset.UTC)
}

val usersDao = UsersDao()
