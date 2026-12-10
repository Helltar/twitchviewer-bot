package com.helltar.twitchviewerbot.database.tables

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.javatime.CurrentTimestampWithTimeZone
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

/** The channels in each user's list. */
object UserChannelsTable : Table("user_channels") {

    val userId = reference("user_id", UsersTable.userId, onDelete = ReferenceOption.CASCADE)
    val channelId = reference("channel_id", ChannelsTable.id, onDelete = ReferenceOption.CASCADE).index()
    val notify = bool("notify").default(false)
    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)

    override val primaryKey = PrimaryKey(userId, channelId)
}
