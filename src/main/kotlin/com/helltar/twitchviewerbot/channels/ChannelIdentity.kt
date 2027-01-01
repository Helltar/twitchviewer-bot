package com.helltar.twitchviewerbot.channels

import com.helltar.twitchviewerbot.database.dao.channelsDao
import com.helltar.twitchviewerbot.twitch.TwitchService
import com.helltar.twitchviewerbot.twitch.TwitchUser
import kotlinx.coroutines.sync.Mutex

// a holder moving to its own new login may find that one held too; twitch keeps a released name for
// months, so more than a step or two cannot really happen
private const val MAX_HOLDER_MOVES = 3

/**
 * Held from finding a channel's id to putting the channel in a list, and by whatever may delete a channel
 * meanwhile: the deletion of unused ones, for between the two steps a channel is in nobody's list, and the
 * daily refresh, which merges a channel into another or replaces it.
 */
internal val channelsLock = Mutex()

/**
 * Records that [account] holds its login now and returns its channel id, see `ChannelsDao.identify`. A
 * channel the login still sits on under another account is that account's: Twitch is asked about it
 * first, and when it still exists it moves to its current login, so `identify` deletes a channel only
 * for an account Twitch no longer has. Throws when Twitch cannot be asked, and when
 * the holder exists but cannot be moved out of the way: it is not deleted then.
 */
suspend fun identifyChannel(twitchService: TwitchService, account: TwitchUser): Int =
    identifyChannel(account, twitchService::fetchUsersByIds)

internal suspend fun identifyChannel(
    account: TwitchUser,
    accountsByIds: (List<String>) -> List<TwitchUser>,
    moves: Int = 0
): Int {
    val holder = channelsDao.holderOf(account.login)

    if (holder != null && holder != account.id)
        accountsByIds(listOf(holder)).forEach { existing ->
            check(existing.login != account.login && moves < MAX_HOLDER_MOVES) {
                "${account.login} is claimed by account ${account.id}, but ${existing.id} still holds it"
            }

            identifyChannel(existing, accountsByIds, moves + 1)
        }

    return channelsDao.identify(account.login, account.id)
}
