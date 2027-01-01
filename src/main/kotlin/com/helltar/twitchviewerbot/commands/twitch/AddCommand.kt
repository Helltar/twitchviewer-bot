package com.helltar.twitchviewerbot.commands.twitch

import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.bot.BotContext
import com.helltar.twitchviewerbot.channels.channelsLock
import com.helltar.twitchviewerbot.channels.identifyChannel
import com.helltar.twitchviewerbot.commands.TwitchCommand
import com.helltar.twitchviewerbot.coroutines.runCatchingPreservingCancellation
import com.helltar.twitchviewerbot.database.dao.channelsDao
import com.helltar.twitchviewerbot.database.dao.userChannelsDao
import com.helltar.twitchviewerbot.twitch.TwitchUser
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.sync.withLock

class AddCommand(botContext: BotContext<MessageContext>) : TwitchCommand(botContext) {

    private companion object {
        const val MAX_SAVED_CHANNELS_PER_USER = 32
        val log = KotlinLogging.logger {}
    }

    override suspend fun run() {
        if (ctx.user().isBot)
            return

        if (arguments.isNotEmpty())
            add(arguments.first())
        else
            replyToMessage(localizedString(Localization.ADD_COMMAND_INFO))
    }

    private suspend fun add(name: String) {
        if (!checkChannelNameAndReplyIfInvalid(name))
            return

        if (userChannelsDao.count(userId) >= MAX_SAVED_CHANNELS_PER_USER) {
            replyToMessage(localizedString(Localization.LIST_FULL).format(dependencies.settings.username))
            return
        }

        val login = name.lowercase()

        // asked before the lock, which everybody's /add shares: twitch may take its time
        val lookup = runCatchingPreservingCancellation { twitchService.fetchUsersByLogins(listOf(login)).firstOrNull() }

        if (lookup.isSuccess && lookup.getOrNull() == null) {
            replyToMessage(localizedString(Localization.CHANNEL_NOT_FOUND).format(login))
            return
        }

        val added = channelsLock.withLock { userChannelsDao.add(userId, channelId(login, lookup)) }

        if (added)
            replyToMessage(localizedString(Localization.CHANNEL_ADDED_TO_LIST).format(login, dependencies.settings.username))
        else
            replyToMessage(localizedString(Localization.CHANNEL_ALREADY_EXISTS_IN_LIST).format(login))
    }

    // when twitch cannot be asked the channel is added as it is stored, unconfirmed if new, and
    // ChannelDirectory sorts it out later. not so once the account is known and only identifying it failed:
    // what is stored under the login may be another account's channel
    private suspend fun channelId(login: String, lookup: Result<TwitchUser?>): Int =
        lookup.fold(
            onSuccess = { identifyChannel(twitchService, it!!) },
            onFailure = {
                log.warn(it) { "could not ask twitch about $login, adding it unconfirmed" }
                channelsDao.idFor(login)
            }
        )
}
