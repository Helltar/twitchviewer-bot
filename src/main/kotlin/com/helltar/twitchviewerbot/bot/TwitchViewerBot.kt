package com.helltar.twitchviewerbot.bot

import com.annimon.tgbotsmodule.BotModule
import com.annimon.tgbotsmodule.BotModuleOptions
import com.annimon.tgbotsmodule.beans.Config
import com.helltar.heartbeat.Heartbeat
import com.helltar.twitchviewerbot.notifications.LiveNotifier
import org.telegram.telegrambots.longpolling.util.DefaultGetUpdatesGenerator

class TwitchViewerBot(
    private val botToken: String,
    private val dependencies: BotDependencies,
    private val heartbeat: Heartbeat
) : BotModule {

    override fun botHandler(_config: Config): TwitchViewerBotHandler {
        // the generator is where the heartbeat hooks in, because the session calls it once per poll
        // cycle before every request. the update consumer would not do: the session skips it entirely
        // on an empty batch, so a bot nobody writes to would look dead within minutes.
        val options =
            BotModuleOptions.create(botToken)
                .getUpdatesGenerator(heartbeat.beatOn(DefaultGetUpdatesGenerator()))
                .build()

        val handler = TwitchViewerBotHandler(options, dependencies)

        // the handler is also the telegram client, so this is the first place a sender exists
        LiveNotifier(dependencies, handler).start()

        return handler
    }
}
