package com.helltar.twitchviewerbot.bot

import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.commands.BotCommand
import com.helltar.twitchviewerbot.database.dao.usersDao
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.telegram.telegrambots.meta.api.methods.ParseMode
import java.util.concurrent.ConcurrentHashMap

object CommandExecutor {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestsMap = ConcurrentHashMap<String, Job>()

    private val log = KotlinLogging.logger {}

    fun executeCommand(botCommand: BotCommand, requestKey: String? = null) {
        val user = botCommand.ctx.user()
        val userId = user.id
        val chat = botCommand.ctx.message().chat
        val commandName = botCommand.javaClass.simpleName

        log.info { "$commandName: ${chat.id} $userId ${user.userName} ${user.firstName} ${chat.title}: ${botCommand.ctx.message().text}" }

        val started =
            tryLaunch(
                RequestKey.forUser(requestKey ?: commandName, userId),
                onFailure = { botCommand.replyToMessageAsync(Localization.localizedString(Localization.SOMETHING_WENT_WRONG, user.languageCode)) }
            ) {
                usersDao.upsert(user, privateChat = chat.isUserChat)
                botCommand.run()
            }

        if (!started)
            botCommand.replyToMessageAsync(Localization.localizedString(Localization.MANY_REQUEST, user.languageCode))
    }

    /** Runs [task] unless one with the same [key] is running, false then. [onFailure] is for telling the user. */
    fun tryLaunch(key: String, onFailure: () -> Unit = {}, task: suspend () -> Unit): Boolean {
        var launched: Job? = null

        // atomic check-and-insert: only one active job per key at a time
        requestsMap.compute(key) { _, existing ->
            if (existing != null && !existing.isCompleted)
                existing
            else
                scope.launch {
                    try {
                        task()
                    } catch (e: CancellationException) {
                        log.debug { "job cancelled --> $key" }
                        throw e
                    } catch (e: Exception) {
                        log.error(e) { "job failed --> $key" }
                        onFailure()
                    }
                }.also { launched = it }
        }

        val job = launched ?: return false

        log.debug { "launch --> $key" }

        // not a finally inside the job: one cancelled before it got a thread never runs its body, and its key
        // would stay in the map for good
        job.invokeOnCompletion {
            requestsMap.remove(key, job)
            log.debug { "remove --> $key (${requestsMap.size})" }
        }

        return true
    }

    fun cancelJobs(ctx: MessageContext) {

        fun replyToMessage(text: String) =
            ctx.replyToMessage(text).setParseMode(ParseMode.HTML).callAsync(ctx.sender)

        val languageCode = ctx.user().languageCode

        if (cancelJobs(ctx.user().id))
            replyToMessage(Localization.localizedString(Localization.TASKS_ARE_CANCELLED, languageCode))
        else
            replyToMessage(Localization.localizedString(Localization.NO_ACTIVE_TASKS, languageCode))
    }

    /** False when the user had nothing running. */
    internal fun cancelJobs(userId: Long): Boolean {
        val activeJobs = requestsMap.filter { it.key.endsWith("@$userId") && it.value.isActive }

        activeJobs.forEach { (key, job) ->
            log.debug { "job.cancel --> $key" }
            job.cancel()
        }

        return activeJobs.isNotEmpty()
    }

    internal fun holds(key: String): Boolean =
        requestsMap.containsKey(key)
}
