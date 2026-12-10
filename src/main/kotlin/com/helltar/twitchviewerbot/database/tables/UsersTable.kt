package com.helltar.twitchviewerbot.database.tables

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.javatime.CurrentTimestampWithTimeZone
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

/** Telegram users, keyed by their Telegram id. */
object UsersTable : Table("users") {

    val userId = long("user_id")
    val firstName = varchar("first_name", 64)
    val username = varchar("username", 32).nullable()
    val languageCode = varchar("language_code", 20).nullable()
    val clipDuration = integer("clip_duration").default(30)

    // whether the bot may message the user first: set once the user writes to it in private, cleared when
    // telegram refuses a message (the bot blocked, the account deleted)
    val privateChatOpen = bool("private_chat_open").default(false)

    val updatedAt = timestampWithTimeZone("updated_at").nullable()
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)

    override val primaryKey = PrimaryKey(userId)
}
