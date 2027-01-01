package com.helltar.twitchviewerbot.commands.twitch.menu

import com.annimon.tgbotsmodule.api.methods.Methods
import com.annimon.tgbotsmodule.commands.CommandBundle
import com.annimon.tgbotsmodule.commands.CommandRegistry
import com.annimon.tgbotsmodule.commands.SimpleCallbackQueryCommand
import com.annimon.tgbotsmodule.commands.authority.For
import com.annimon.tgbotsmodule.commands.context.CallbackQueryContext
import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.Localization.localizedString
import com.helltar.twitchviewerbot.bot.*
import com.helltar.twitchviewerbot.commands.twitch.ClipCommand
import com.helltar.twitchviewerbot.media.ClipFormat
import com.helltar.twitchviewerbot.commands.twitch.ScreenshotCommand
import com.helltar.twitchviewerbot.database.dao.userChannelsDao
import com.helltar.twitchviewerbot.database.dao.usersDao
import com.helltar.twitchviewerbot.text.toTwitchHtmlLink
import io.github.oshai.kotlinlogging.KotlinLogging
import org.telegram.telegrambots.meta.api.methods.ActionType
import org.telegram.telegrambots.meta.api.methods.ParseMode
import org.telegram.telegrambots.meta.api.methods.send.SendChatAction
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText
import org.telegram.telegrambots.meta.api.objects.Update
import org.telegram.telegrambots.meta.api.objects.message.Message
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup
import org.telegram.telegrambots.meta.exceptions.TelegramApiException
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException

class MenuHandler(private val dependencies: BotDependencies) : CommandBundle<For> {

    private companion object {
        val SELF_ANSWERING = setOf(MenuAction.NOTIFY, MenuAction.NOTIFY_FROM_ALERT)
        val log = KotlinLogging.logger {}
    }

    override fun register(registry: CommandRegistry<For>) {
        registry.splitCallbackCommandByWhitespace()

        MenuAction.entries.forEach { action ->
            registry.register(SimpleCallbackQueryCommand(action.code) { onClick(it) })
        }
    }

    private fun onClick(ctx: CallbackQueryContext) {
        val callback = MenuCallback.parse(ctx.data()) ?: return
        val user = ctx.user()

        log.debug { "menu callback: ${ctx.data()}" }

        // the owner in the data is only what the client claims: a forged one would let a user rewrite somebody
        // else's menu in a group. the keyboard telegram sends along tells whose it is. a message too old comes
        // without one: in private it can only be the user's own, in a group a new menu is the way on, as it is
        // for a menu closed in the meantime
        val message = ctx.message()

        val menuOwner =
            if (message == null && ctx.callbackQuery().message?.chat?.isUserChat == true)
                user.id
            else
                MenuCallback.ownerOf(message?.replyMarkup)

        if (menuOwner == null) {
            ctx.answer(localizedString(Localization.USER_CLOSE_LIST, user.languageCode).format(dependencies.settings.username))
                .callAsync(ctx.sender)

            return
        }

        if (user.id != callback.ownerId || user.id != menuOwner) {
            ctx.answer(localizedString(Localization.DONT_TOUCH_IS_NOT_YOUR_LIST, user.languageCode).format(user.firstName))
                .callAsync(ctx.sender)

            return
        }

        val started = CommandExecutor.tryLaunch(requestKey(callback), onFailure = { reportFailure(ctx, callback) }) { dispatch(ctx, callback) }

        // acknowledge immediately so the client stops showing the button spinner;
        // long-running actions (clip/screenshot) keep working in the launched job.
        // the notification switches answer themselves, with a toast or an alert saying what happened
        if (started) {
            if (callback.action !in SELF_ANSWERING)
                ctx.answer("").callAsync(ctx.sender)
        } else
            ctx.answer(localizedString(Localization.MANY_REQUEST, user.languageCode)).callAsync(ctx.sender)
    }

    private fun reportFailure(ctx: CallbackQueryContext, callback: MenuCallback) {
        val text = localizedString(Localization.SOMETHING_WENT_WRONG, ctx.user().languageCode)

        // the other buttons have been answered by now, and a click takes only one answer
        if (callback.action in SELF_ANSWERING)
            ctx.answer(text).callAsync(ctx.sender)
        else
            Methods.sendMessage(ctx.callbackQuery().message.chatId, text).callAsync(ctx.sender)
    }

    private suspend fun dispatch(ctx: CallbackQueryContext, callback: MenuCallback) {
        val ownerId = callback.ownerId
        val languageCode = usersDao.languageCode(ownerId)
        val menu = ChannelMenu(dependencies, ownerId, languageCode)

        when (callback.action) {
            MenuAction.OPEN_CHANNEL -> openChannel(ctx, callback, menu, languageCode)
            MenuAction.BACK, MenuAction.PAGE -> showMenu(ctx, menu, ownerId, callback.page, languageCode)

            MenuAction.DELETE_CHANNEL -> {
                callback.channel?.let { userChannelsDao.delete(ownerId, it) }
                showMenu(ctx, menu, ownerId, callback.page, languageCode)
            }

            MenuAction.CLOSE ->
                editMessage(
                    ctx,
                    localizedString(Localization.USER_CLOSE_LIST, languageCode).format(dependencies.settings.username)
                )

            MenuAction.OPEN_SETTINGS -> showSettings(ctx, menu, ownerId, callback.page, languageCode)

            MenuAction.SET_DURATION -> {
                val duration = callback.value

                if (duration != null && duration in CLIP_DURATION_PRESETS)
                    usersDao.setClipDuration(ownerId, duration)

                showSettings(ctx, menu, ownerId, callback.page, languageCode)
            }

            MenuAction.NOTIFY -> switchNotify(ctx, callback, menu, languageCode)
            MenuAction.NOTIFY_FROM_ALERT -> switchNotifyFromAlert(ctx, callback, menu, languageCode)

            MenuAction.CLIP_ONE -> callback.channel?.let { clipCommand(ctx, ownerId, languageCode).clip(it) }

            MenuAction.CLIP_AUDIO_ONE ->
                callback.channel?.let { clipCommand(ctx, ownerId, languageCode, ClipFormat.AUDIO).clip(it) }

            MenuAction.CLIP_ALL -> withChannels(ownerId) {
                clipCommand(
                    ctx,
                    ownerId,
                    languageCode
                ).fetchAndSendClips(it)
            }

            MenuAction.SCREENSHOT_ALL -> withChannels(ownerId) {
                screenshotCommand(
                    ctx,
                    ownerId,
                    languageCode
                ).fetchAndSendScreenshots(it)
            }
        }
    }

    private suspend fun openChannel(
        ctx: CallbackQueryContext,
        callback: MenuCallback,
        menu: ChannelMenu,
        languageCode: String?
    ) {
        val channel = callback.channel ?: return

        // the button knows what was live when its menu was made, which may be yesterday
        val current = callback.copy(live = menu.isLive(channel) ?: callback.live)
        showChannel(ctx, current, channel, channel in userChannelsDao.notifying(callback.ownerId), menu, languageCode)
    }

    private fun showChannel(
        ctx: CallbackQueryContext,
        callback: MenuCallback,
        channel: String,
        notify: Boolean,
        menu: ChannelMenu,
        languageCode: String?
    ) {
        // the clip buttons are only there for a live channel, so the title says which case this is
        val titleKey = if (callback.live) Localization.TITLE_CHANNEL_LIVE else Localization.TITLE_CHANNEL_OFFLINE
        val title = localizedString(titleKey, languageCode).format(channel.toTwitchHtmlLink(channel))

        editMessage(ctx, title, menu.channelMarkup(channel, callback.live, notify, callback.page))
    }

    /** The 🔔 switch of a channel in the menu, which may be open in a group. */
    private suspend fun switchNotify(ctx: CallbackQueryContext, callback: MenuCallback, menu: ChannelMenu, languageCode: String?) {
        val channel = callback.channel
        val enable = callback.value == 1

        if (channel == null) {
            ctx.answer("").callAsync(ctx.sender)
            return
        }

        // notifications go to the private chat, which the bot cannot open by itself
        if (enable && !privateChatOpen(ctx, callback.ownerId)) {
            ctx.answerAsAlert(localizedString(Localization.NOTIFY_NEEDS_PRIVATE_CHAT, languageCode).format(dependencies.settings.username))
                .callAsync(ctx.sender)

            return
        }

        if (!userChannelsDao.setNotify(callback.ownerId, channel, enable)) {
            // deleted from another menu in the meantime
            ctx.answer("").callAsync(ctx.sender)
            showMenu(ctx, menu, callback.ownerId, callback.page, languageCode)
            return
        }

        ctx.answer(notifyToast(enable, channel, languageCode)).callAsync(ctx.sender)
        showChannel(ctx, callback, channel, enable, menu, languageCode)
    }

    /** The switch under a notification, which is always in the private chat. */
    private suspend fun switchNotifyFromAlert(ctx: CallbackQueryContext, callback: MenuCallback, menu: ChannelMenu, languageCode: String?) {
        val channel = callback.channel
        val enable = callback.value == 1

        if (channel == null || !userChannelsDao.setNotify(callback.ownerId, channel, enable)) {
            ctx.answer("").callAsync(ctx.sender)
            return
        }

        ctx.answer(notifyToast(enable, channel, languageCode)).callAsync(ctx.sender)

        val message = ctx.callbackQuery().message

        Methods.editMessageReplyMarkup(message.chatId, message.messageId)
            .setReplyMarkup(menu.notificationMarkup(channel, enable))
            .call(ctx.sender)
    }

    private suspend fun privateChatOpen(ctx: CallbackQueryContext, ownerId: Long): Boolean {
        val open =
            ctx.callbackQuery().message.chat.isUserChat
                    || usersDao.isPrivateChatOpen(ownerId)
                    || canReachPrivateChat(ctx, ownerId)

        if (open)
            usersDao.setPrivateChatOpen(ownerId, true)

        return open
    }

    // the flag only learns of a private chat from what happens after it was added, so a user who wrote to the
    // bot in private before has it off. a chat action is the one way to ask telegram without sending a
    // message: it fails with 403 when the user never started the bot or blocked it, and otherwise shows
    // "typing" for a few seconds to someone who happens to have that chat open
    private fun canReachPrivateChat(ctx: CallbackQueryContext, userId: Long): Boolean =
        try {
            ctx.sender.execute(SendChatAction.builder().chatId(userId).action(ActionType.TYPING.toString()).build())
        } catch (e: TelegramApiRequestException) {
            log.debug { "private chat of $userId is not reachable: ${e.apiResponse}" }
            false
        } catch (e: TelegramApiException) {
            log.warn(e) { "could not check the private chat of $userId" }
            false
        }

    private fun notifyToast(enabled: Boolean, channel: String, languageCode: String?) =
        localizedString(if (enabled) Localization.NOTIFY_ENABLED else Localization.NOTIFY_DISABLED, languageCode).format(channel)

    private suspend fun showMenu(
        ctx: CallbackQueryContext,
        menu: ChannelMenu,
        ownerId: Long,
        page: Int,
        languageCode: String?
    ) {
        if (!userChannelsDao.hasChannels(ownerId))
            editMessage(ctx, localizedString(Localization.LIST_IS_EMPTY, languageCode))
        else
            menu.main(page).let { editMessage(ctx, it.text, it.markup) }
    }

    private suspend fun showSettings(
        ctx: CallbackQueryContext,
        menu: ChannelMenu,
        ownerId: Long,
        page: Int,
        languageCode: String?
    ) {
        val duration = usersDao.clipDuration(ownerId)

        editMessage(
            ctx,
            localizedString(Localization.TITLE_SETTINGS, languageCode).format(duration),
            menu.settingsMarkup(duration, page)
        )
    }

    private suspend inline fun withChannels(ownerId: Long, action: (List<String>) -> Unit) {
        val channels = userChannelsDao.list(ownerId)
        if (channels.isNotEmpty()) action(channels)
    }

    private fun clipCommand(
        ctx: CallbackQueryContext,
        ownerId: Long,
        languageCode: String?,
        format: ClipFormat = ClipFormat.VIDEO
    ): ClipCommand =
        ClipCommand(commandContext(ctx, ownerId, languageCode), format)

    private fun screenshotCommand(ctx: CallbackQueryContext, ownerId: Long, languageCode: String?): ScreenshotCommand =
        ScreenshotCommand(commandContext(ctx, ownerId, languageCode))

    private fun commandContext(
        ctx: CallbackQueryContext,
        ownerId: Long,
        languageCode: String?
    ): BotContext<MessageContext> =
        BotContext(
            MessageContext(ctx.sender, Update().apply { message = ctx.menuMessage() }, ""),
            dependencies,
            Actor(ownerId, languageCode)
        )

    // telegram leaves the content out of a message that is too old or deleted, and the library gives null for
    // it. the chat and the id are still there, and they are all a reply needs
    private fun CallbackQueryContext.menuMessage(): Message =
        message() ?: callbackQuery().message.let { Message.builder().chat(it.chat).messageId(it.messageId).build() }

    private fun editMessage(ctx: CallbackQueryContext, text: String, replyMarkup: InlineKeyboardMarkup? = null) {
        val message = ctx.callbackQuery().message

        val edit =
            EditMessageText.builder()
                .chatId(message.chatId)
                .messageId(message.messageId)
                .text(text)
                .replyMarkup(replyMarkup)
                .parseMode(ParseMode.HTML)
                .disableWebPagePreview(true)
                .build()

        try {
            ctx.sender.execute(edit)
        } catch (e: TelegramApiException) {
            // pressing the clip length already chosen, or a button twice, changes nothing
            if ((e as? TelegramApiRequestException)?.apiResponse?.contains("message is not modified") != true)
                log.error(e) { "could not edit the menu of ${ctx.user().id}" }
        }
    }

    private fun requestKey(callback: MenuCallback): String =
        when (callback.action) {
            // clips run side by side and share the user's recording slots, see ClipSlots
            MenuAction.CLIP_ONE, MenuAction.CLIP_AUDIO_ONE, MenuAction.CLIP_ALL ->
                RequestKey.forUser(RequestKey.unique(RequestKey.CLIP), callback.ownerId)

            MenuAction.SCREENSHOT_ALL -> RequestKey.forUser(RequestKey.SCREENSHOT, callback.ownerId)

            else -> RequestKey.forUser(RequestKey.MENU, callback.ownerId)
        }
}
