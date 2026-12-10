package com.helltar.twitchviewerbot.database.tables

import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.javatime.CurrentTimestampWithTimeZone
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

/**
 * Every Twitch channel somebody has in a list, once. [login] is what Twitch is asked by; [twitchId] is the
 * account behind it, which survives a rename and is null until Twitch has confirmed the channel exists.
 */
object ChannelsTable : IntIdTable("channels") {

    val login = varchar("login", 25).uniqueIndex()
    val twitchId = varchar("twitch_id", 32).nullable().uniqueIndex()

    // the last stream seen live, for live notifications: each stream is announced once
    val streamId = varchar("stream_id", 32).nullable()
    val lastSeenLiveAt = timestampWithTimeZone("last_seen_live_at").nullable()

    val createdAt = timestampWithTimeZone("created_at").defaultExpression(CurrentTimestampWithTimeZone)
}
