package com.helltar.twitchviewerbot.channels

import com.helltar.twitchviewerbot.coroutines.runCatchingPreservingCancellation
import com.helltar.twitchviewerbot.database.dao.channelsDao
import com.helltar.twitchviewerbot.twitch.TwitchService
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.*
import kotlin.time.Duration.Companion.hours

/**
 * Keeps the channels table in step with Twitch, once at startup and then daily: follows accounts that
 * renamed, confirms channels added while Twitch could not be asked (or before channels had Twitch ids),
 * and deletes channels nobody has in a list. A channel Twitch does not know (banned, deleted, a typo from
 * before /add checked) stays as it is and is asked about again the next day.
 */
class ChannelDirectory(private val twitchService: TwitchService) {

    private companion object {
        val REFRESH_INTERVAL = 24.hours
        val log = KotlinLogging.logger {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        scope.launch {
            while (isActive) {
                runCatchingPreservingCancellation { refresh() }
                    .onFailure { log.error(it) { "channel refresh failed" } }

                delay(REFRESH_INTERVAL)
            }
        }
    }

    private suspend fun refresh() {
        // renames first, so that a login confirmed below finds the account that moved to it
        val known = channelsDao.confirmed().associate { it.twitchId to it.login }
        val renamed = twitchService.fetchUsersByIds(known.keys.toList()).filter { known[it.id] != it.login }

        renamed.forEach { account ->
            log.info { "channel renamed: ${known[account.id]} → ${account.login}" }
            channelsDao.identify(account.login, account.id)
        }

        val unconfirmed = channelsDao.unconfirmed()
        val confirmed = twitchService.fetchUsersByLogins(unconfirmed)

        confirmed.forEach { channelsDao.identify(it.login, it.id) }

        val deleted = channelsDao.deleteUnused()

        log.info {
            "channels refreshed: ${known.size} known, ${renamed.size} renamed, " +
                    "${confirmed.size} of ${unconfirmed.size} confirmed, $deleted unused deleted"
        }
    }
}
