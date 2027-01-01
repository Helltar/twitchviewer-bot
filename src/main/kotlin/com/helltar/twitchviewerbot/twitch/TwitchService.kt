package com.helltar.twitchviewerbot.twitch

import com.github.twitch4j.TwitchClientBuilder
import com.github.twitch4j.helix.TwitchHelix
import com.github.twitch4j.helix.domain.Stream
import com.github.twitch4j.helix.domain.UserList
import com.netflix.hystrix.HystrixCommand
import com.helltar.twitchviewerbot.TwitchConfig
import io.github.oshai.kotlinlogging.KotlinLogging

class TwitchService(config: TwitchConfig) {

    private companion object {
        const val MAX_STREAMS_PER_REQUEST = 100
        const val MAX_USERS_PER_REQUEST = 100

        // requests past the 10 that run at once wait instead of failing on the spot, as they do by default
        const val REQUEST_QUEUE_SIZE = 50

        const val THUMBNAIL_HEIGHT = 1080
        const val THUMBNAIL_WIDTH = 1920
        val log = KotlinLogging.logger {}
    }

    private val twitch =
        RenewingClient {
            TwitchClientBuilder
                .builder()
                .withClientId(config.clientId)
                .withClientSecret(config.clientSecret)
                .withEnableHelix(true)
                .withRequestQueueSize(REQUEST_QUEUE_SIZE)
                .build()
        }

    // twitch answers a request with one malformed login in it with 400 and nothing else, so a single such
    // channel would take down the lookup of everybody's. no account can have one anyway
    fun fetchActiveStreams(userLogins: List<String>): List<StreamInfo> {
        val uniqueLogins =
            userLogins
                .filter(TwitchLogin::isValid)
                .distinctBy { it.lowercase() }

        if (uniqueLogins.isEmpty())
            return emptyList()

        return try {
            uniqueLogins
                .chunked(MAX_STREAMS_PER_REQUEST)
                .flatMap { loginsChunk ->
                    twitch
                        .ask { it.helix.getStreams(null, null, null, loginsChunk.size, null, null, null, loginsChunk).execute() }
                        .streams
                        .map(::mapStream)
                }
        } catch (e: Exception) {
            log.error(e) { "failed to fetch active Twitch streams for ${uniqueLogins.size} channel(s)" }
            throw e
        }
    }

    /** The accounts behind [logins]; a login with no account (never existed, banned, deleted) is left out. */
    fun fetchUsersByLogins(logins: List<String>): List<TwitchUser> =
        fetchUsers(logins.filter(TwitchLogin::isValid).distinct()) { helix, chunk -> helix.getUsers(null, null, chunk) }

    /** The accounts with [ids], under their current logins. */
    fun fetchUsersByIds(ids: List<String>): List<TwitchUser> =
        fetchUsers(ids.distinct()) { helix, chunk -> helix.getUsers(null, chunk, null) }

    private fun fetchUsers(keys: List<String>, request: (TwitchHelix, List<String>) -> HystrixCommand<UserList>): List<TwitchUser> =
        keys
            .chunked(MAX_USERS_PER_REQUEST)
            .flatMap { chunk -> twitch.ask { request(it.helix, chunk).execute() }.users.map { TwitchUser(it.id, it.login.lowercase()) } }

    private fun mapStream(stream: Stream): StreamInfo {
        val thumbnailUrl = stream.getThumbnailUrl(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT) + "?t=${System.currentTimeMillis()}"

        return StreamInfo(
            stream.id,
            stream.userLogin,
            stream.userName,
            stream.title,
            stream.viewerCount,
            stream.gameName,
            thumbnailUrl,
            stream.startedAtInstant
        )
    }
}
