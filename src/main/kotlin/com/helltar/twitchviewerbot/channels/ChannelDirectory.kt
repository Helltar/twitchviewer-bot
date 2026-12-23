package com.helltar.twitchviewerbot.channels

import com.helltar.twitchviewerbot.coroutines.runCatchingPreservingCancellation
import com.helltar.twitchviewerbot.database.dao.channelsDao
import com.helltar.twitchviewerbot.twitch.TwitchService
import com.helltar.twitchviewerbot.twitch.TwitchUser
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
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

        orderRenames(renamed, known).forEach { account ->
            log.info { "channel renamed: ${known[account.id]} → ${account.login}" }
            identifyChannel(twitchService, account)
        }

        val unconfirmed = channelsDao.unconfirmed()
        val confirmed = twitchService.fetchUsersByLogins(unconfirmed)

        confirmed.forEach { identifyChannel(twitchService, it) }

        val deleted = unusedChannelsLock.withLock { channelsDao.deleteUnused() }

        log.info {
            "channels refreshed: ${known.size} known, ${renamed.size} renamed, " +
                    "${confirmed.size} of ${unconfirmed.size} confirmed, $deleted unused deleted"
        }
    }
}

/**
 * [renamed] ordered so that an account taking a login another renamed account still holds ([known]: id to
 * login before the renames) comes after that one, or `identify` would take the holder for gone and delete
 * its channel. A cycle cannot happen on Twitch, which holds a released name for months; if one did, what
 * is left goes in as it is.
 */
internal fun orderRenames(renamed: List<TwitchUser>, known: Map<String, String>): List<TwitchUser> {
    val holders = known.entries.associate { (id, login) -> login to id }
    val pending = renamed.associateByTo(LinkedHashMap()) { it.id }
    val ordered = mutableListOf<TwitchUser>()

    while (pending.isNotEmpty()) {
        val ready = pending.values.filter { account -> holders[account.login].let { it == null || it == account.id || it !in pending } }

        ready.ifEmpty { pending.values.toList() }.forEach { account ->
            pending.remove(account.id)
            ordered += account
        }
    }

    return ordered
}
