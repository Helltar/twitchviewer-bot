package com.helltar.twitchviewerbot.database.dao

import com.helltar.twitchviewerbot.database.Database.dbTransaction
import com.helltar.twitchviewerbot.database.tables.ChannelStreamsTable
import com.helltar.twitchviewerbot.notifications.SeenStream
import com.helltar.twitchviewerbot.twitch.StreamInfo
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.r2dbc.batchUpsert
import org.jetbrains.exposed.v1.r2dbc.deleteWhere
import org.jetbrains.exposed.v1.r2dbc.selectAll
import java.time.Instant

class ChannelStreamsDao {

    suspend fun load(channels: Collection<String>): Map<String, SeenStream> = dbTransaction {
        if (channels.isEmpty())
            return@dbTransaction emptyMap()

        ChannelStreamsTable
            .selectAll()
            .where { ChannelStreamsTable.channelName inList channels }
            .map { it[ChannelStreamsTable.channelName] to SeenStream(it[ChannelStreamsTable.streamId], it[ChannelStreamsTable.lastSeenLiveAt]) }
            .toList()
            .toMap()
    }

    suspend fun markLive(streams: List<StreamInfo>, now: Instant) = dbTransaction {
        ChannelStreamsTable.batchUpsert(streams, shouldReturnGeneratedValues = false) { stream ->
            this[ChannelStreamsTable.channelName] = stream.login.lowercase()
            this[ChannelStreamsTable.streamId] = stream.id
            this[ChannelStreamsTable.lastSeenLiveAt] = now
        }
    }

    suspend fun deleteSeenBefore(time: Instant) = dbTransaction {
        ChannelStreamsTable.deleteWhere { lastSeenLiveAt less time }
    }
}

val channelStreamsDao = ChannelStreamsDao()
