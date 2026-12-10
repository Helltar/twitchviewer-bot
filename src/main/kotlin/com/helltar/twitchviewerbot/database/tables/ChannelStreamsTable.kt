package com.helltar.twitchviewerbot.database.tables

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.javatime.timestamp

/** The last stream seen for each channel somebody gets notifications for, so a stream is announced once. */
object ChannelStreamsTable : Table("channel_streams") {

    val channelName = varchar("channel_name", 25)
    val streamId = varchar("stream_id", 32)
    val lastSeenLiveAt = timestamp("last_seen_live_at")

    override val primaryKey = PrimaryKey(channelName)
}
