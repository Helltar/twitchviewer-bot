package com.helltar.twitchviewerbot.bot

import com.annimon.tgbotsmodule.BotModuleOptions
import com.helltar.heartbeat.Heartbeat
import com.helltar.twitchviewerbot.notifications.LiveNotifier
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication
import org.telegram.telegrambots.longpolling.util.ExponentialBackOff
import org.telegram.telegrambots.longpolling.util.TelegramOkHttpClientFactory
import org.telegram.telegrambots.meta.TelegramUrl
import tools.jackson.databind.json.JsonMapper
import java.util.concurrent.Executors

class TwitchViewerBot(
    private val botToken: String,
    private val dependencies: BotDependencies,
    private val heartbeat: Heartbeat
) {

    private companion object {
        const val MAX_POLLING_RETRY_INTERVAL_MILLIS = 30_000
    }

    /** Fails when Telegram cannot be reached or refuses the token. */
    fun start() {
        val handler = TwitchViewerBotHandler(BotModuleOptions.createDefault(botToken), dependencies)

        // the generator is where the heartbeat hooks in, because the session calls it once per poll
        // cycle before every request. the update consumer would not do: the session skips it entirely
        // on an empty batch, so a bot nobody writes to would look dead within minutes.
        longPollingApplication()
            .registerBot(botToken, { TelegramUrl.DEFAULT_URL }, heartbeat.beatOn(::TolerantGetUpdates), handler)

        // the handler is also the telegram client, so this is the first place a sender exists
        LiveNotifier(dependencies, handler).start()
    }

    /*
     * after 15 minutes without a successful request the default backoff starts to wait 15 minutes between the
     * attempts, so the bot would stay deaf that long after telegram is back: hence no limit to the time. the
     * interval is random, up to one and a half of the maximum, and together with the 100 seconds a hanging request
     * takes to time out it has to stay below the 180 seconds after which the heartbeat calls the loop stalled.
     */
    private fun longPollingApplication() =
        TelegramBotsLongPollingApplication(
            ::JsonMapper,
            TelegramOkHttpClientFactory.DefaultOkHttpClientCreator(),
            { Executors.newSingleThreadScheduledExecutor() },
            {
                ExponentialBackOff.Builder()
                    .setMaxIntervalMillis(MAX_POLLING_RETRY_INTERVAL_MILLIS)
                    .setMaxElapsedTimeMillis(Int.MAX_VALUE)
                    .build()
            }
        )
}
