package com.helltar.twitchviewerbot

import com.helltar.heartbeat.Heartbeat
import com.helltar.twitchviewerbot.bot.BotDependencies
import com.helltar.twitchviewerbot.bot.TwitchViewerBot
import com.helltar.twitchviewerbot.bot.toBotSettings
import com.helltar.twitchviewerbot.channels.ChannelDirectory
import com.helltar.twitchviewerbot.database.Database
import com.helltar.twitchviewerbot.media.ClipTempStorage
import com.helltar.twitchviewerbot.twitch.TwitchService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.telegram.telegrambots.meta.exceptions.TelegramApiException
import kotlin.system.exitProcess

private val log = KotlinLogging.logger {}

fun main() {
    Database.init(Config.database)

    ClipTempStorage.init()

    val telegram = Config.telegram
    val twitchService = TwitchService(Config.twitch)

    val dependencies =
        BotDependencies(
            settings = telegram.toBotSettings(),
            twitchService = twitchService
        )

    ChannelDirectory(twitchService).start()

    // an error out of the polling, rather than an exception, ends it for good while the process stays up, and docker
    // does not restart a container for being unhealthy
    val heartbeat = Heartbeat(onStall = { exitProcess(1) }).start()

    try {
        TwitchViewerBot(telegram.token, dependencies, heartbeat).start()
    } catch (e: TelegramApiException) {
        // the threads already running would keep a bot that never polls alive and idle: exiting hands the
        // retry to the container runtime.
        log.error(e) { "Long polling did not start, exiting so the container is restarted" }
        exitProcess(1)
    }
}
