package com.helltar.twitchviewerbot.commands.twitch

import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.bot.BotContext
import com.helltar.twitchviewerbot.channels.identifyChannel
import com.helltar.twitchviewerbot.channels.unusedChannelsLock
import com.helltar.twitchviewerbot.commands.TwitchCommand
import com.helltar.twitchviewerbot.coroutines.runCatchingPreservingCancellation
import com.helltar.twitchviewerbot.database.dao.channelsDao
import com.helltar.twitchviewerbot.database.dao.userChannelsDao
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

        val added =
            unusedChannelsLock.withLock { channelId(login)?.let { userChannelsDao.add(userId, it) } }
                ?: run {
                    replyToMessage(localizedString(Localization.CHANNEL_NOT_FOUND).format(login))
                    return
                }

        if (added)
            replyToMessage(localizedString(Localization.CHANNEL_ADDED_TO_LIST).format(login, dependencies.settings.username))
        else
            replyToMessage(localizedString(Localization.CHANNEL_ALREADY_EXISTS_IN_LIST).format(login))
    }

    // null when twitch has no such channel. when twitch cannot be asked the channel is added as it is
    // stored, unconfirmed if new, and ChannelDirectory sorts it out later
    private suspend fun channelId(login: String): Int? =
        runCatchingPreservingCancellation {
            val account = twitchService.fetchUsersByLogins(listOf(login)).firstOrNull() ?: return null
            identifyChannel(twitchService, account)
        }
            .getOrElse {
                log.warn(it) { "could not identify $login, adding it unconfirmed" }
                channelsDao.idFor(login)
            }
}
