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
 * renamed, drops those gone whose login another account has taken, confirms channels added while Twitch
 * could not be asked (or before channels had Twitch ids), and deletes channels nobody has in a list. Any
 * other channel Twitch does not know (banned, deleted, a typo from before /add checked) stays as it is and
 * is asked about again the next day.
 */
class ChannelDirectory(private val twitchService: TwitchService) {

    private companion object {
        val REFRESH_INTERVAL = 24.hours
        val RETRY_INTERVAL = 1.hours
        val log = KotlinLogging.logger {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start() {
        scope.launch {
            while (isActive) {
                val refreshed =
                    runCatchingPreservingCancellation { refresh() }
                        .onFailure { log.error(it) { "channel refresh failed, trying again in $RETRY_INTERVAL" } }

                delay(if (refreshed.isSuccess) REFRESH_INTERVAL else RETRY_INTERVAL)
            }
        }
    }

    private suspend fun refresh() {
        // renames first, so that a login confirmed below finds the account that moved to it
        val known = channelsDao.confirmed().associate { it.twitchId to it.login }
        val accounts = twitchService.fetchUsersByIds(known.keys.toList())
        val renamed = accounts.filter { known[it.id] != it.login }

        val failed = mutableListOf<String>()

        orderRenames(renamed, known).forEach { account ->
            log.info { "channel renamed: ${known[account.id]} → ${account.login}" }
            identify(account, failed)
        }

        // streams are looked up by login, so whoever took the login of a gone account would be announced to
        // that account's followers
        val gone = known - accounts.map { it.id }.toSet()
        val successors = twitchService.fetchUsersByLogins(gone.values.toList()).filter { it.id !in known }

        successors.forEach { account ->
            log.info { "${account.login} belongs to another account now: ${account.id}" }
            identify(account, failed)
        }

        val unconfirmed = channelsDao.unconfirmed()
        val confirmed = twitchService.fetchUsersByLogins(unconfirmed)

        confirmed.forEach { identify(it, failed) }

        val deleted = channelsLock.withLock { channelsDao.deleteUnused() }

        log.info {
            "channels refreshed: ${known.size} known, ${renamed.size} renamed, " +
                    "${successors.size} replaced, ${confirmed.size} of ${unconfirmed.size} confirmed, $deleted unused deleted"
        }

        check(failed.isEmpty()) { "could not identify ${failed.joinToString()}" }
    }

    // one account failing must not keep the rest from being refreshed, so it goes to [failed]
    private suspend fun identify(account: TwitchUser, failed: MutableList<String>) {
        runCatchingPreservingCancellation { channelsLock.withLock { identifyChannel(twitchService, account) } }
            .onFailure {
                log.error(it) { "could not identify ${account.login} (${account.id})" }
                failed += account.login
            }
    }
}

/**
 * [renamed] ordered so that an account taking a login another renamed account still holds ([known]: id to
 * login before the renames) comes after that one, which has then left the login free. A cycle cannot happen on
 * Twitch, which holds a released name for months; if one did, what is left goes in as it is and fails.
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
