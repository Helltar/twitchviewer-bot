package com.helltar.twitchviewerbot.twitch

import com.github.twitch4j.common.exception.UnauthorizedException
import io.github.oshai.kotlinlogging.KotlinLogging

/**
 * A client that is made anew once Twitch refuses its token. An app token lives for some two months, and
 * twitch4j gets one per client and keeps it for good, so a bot up for longer would lose Twitch altogether.
 */
internal class RenewingClient<C : AutoCloseable>(private val connect: () -> C) {

    private companion object {
        val log = KotlinLogging.logger {}
    }

    @Volatile
    private var client = connect()

    /** Runs [request], once more with a new client when the token turned out to be refused. */
    fun <T> ask(request: (C) -> T): T {
        val used = client

        return try {
            request(used)
        } catch (e: Exception) {
            // hystrix wraps what the request threw
            if (generateSequence<Throwable>(e) { it.cause }.none { it is UnauthorizedException })
                throw e

            request(renewed(used))
        }
    }

    // several requests may find the token refused at once: the first one renews it for all
    @Synchronized
    private fun renewed(refused: C): C {
        if (client === refused) {
            log.info { "twitch refused the token, getting a new one" }
            client = connect()
            runCatching { refused.close() }.onFailure { log.warn(it) { "could not close the old twitch client" } }
        }

        return client
    }
}
