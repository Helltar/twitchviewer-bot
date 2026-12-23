package com.helltar.twitchviewerbot.commands

import com.annimon.tgbotsmodule.api.methods.Methods
import com.annimon.tgbotsmodule.commands.context.MessageContext
import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.media.VideoInfo
import org.telegram.telegrambots.meta.api.methods.ParseMode
import org.telegram.telegrambots.meta.api.objects.InputFile
import org.telegram.telegrambots.meta.api.objects.ReplyParameters
import org.telegram.telegrambots.meta.api.objects.media.InputMediaPhoto
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup
import java.io.File

abstract class BotCommand(
    val ctx: MessageContext,
    protected val userId: Long = ctx.user().id,
    protected val languageCode: String? = ctx.user().languageCode
) {

    protected val arguments: Array<String> = ctx.arguments()

    abstract suspend fun run()

    // the library's call() does not throw when telegram refuses a request or cannot be reached: it logs the
    // error and returns null, or an empty list for an album. the helpers below pass that on

    /** The id of the sent message, null when it was not sent. */
    fun replyToMessage(text: String, webPagePreview: Boolean = false, replyMarkup: InlineKeyboardMarkup? = null): Int? =
        ctx.replyToMessage(text)
            .setReplyMarkup(replyMarkup)
            .setParseMode(ParseMode.HTML)
            .setWebPagePreviewEnabled(webPagePreview)
            .call(ctx.sender)
            ?.messageId

    fun replyToMessageAsync(text: String, webPagePreview: Boolean = false, replyMarkup: InlineKeyboardMarkup? = null) {
        ctx.replyToMessage(text)
            .setReplyMarkup(replyMarkup)
            .setParseMode(ParseMode.HTML)
            .setWebPagePreviewEnabled(webPagePreview)
            .callAsync(ctx.sender)
    }

    // not ctx.replyToMessageWithMediaGroup(): telegrambots before 10 sends its allow_sending_without_reply as
    // allow_paid_broadcast too, and telegram refuses the album with FLOODSKIP_NOT_ALLOWED
    /** True when the album was sent, as with the other media below. */
    protected fun replyToMessageWithMediaGroup(media: List<InputMediaPhoto>): Boolean =
        !ctx.replyWithMediaGroup()
            .setReplyParameters(ReplyParameters.builder().messageId(ctx.messageId()).allowSendingWithoutReply(true).build())
            .setMedias(media)
            .call(ctx.sender)
            .isNullOrEmpty()

    protected fun replyToMessageWithPhoto(photo: ByteArray, displayName: String, caption: String): Boolean =
        ctx.replyToMessageWithPhoto()
            .setFile(displayName, photo.inputStream())
            .setCaption(caption)
            .setParseMode(ParseMode.HTML)
            .call(ctx.sender) != null

    protected fun replyToMessageWithVideo(
        file: File,
        displayName: String,
        caption: String,
        videoInfo: VideoInfo? = null
    ): Boolean =
        ctx.replyToMessageWithVideo()
            .setFile(InputFile(file, displayName))
            .setCaption(caption)
            .setParseMode(ParseMode.HTML)
            .setSupportsStreaming(true)
            .apply {
                videoInfo?.width?.let { setWidth(it) }
                videoInfo?.height?.let { setHeight(it) }
                videoInfo?.durationSec?.let { setDuration(it) }
            }
            .call(ctx.sender) != null

    protected fun replyToMessageWithAudio(
        file: File,
        displayName: String,
        performer: String,
        caption: String,
        durationSec: Int
    ): Boolean =
        ctx.replyToMessageWithAudio()
            .setFile(InputFile(file, displayName))
            .setTitle(displayName.substringBeforeLast('.'))
            .setPerformer(performer)
            .setDuration(durationSec)
            .setCaption(caption)
            .setParseMode(ParseMode.HTML)
            .call(ctx.sender) != null

    protected fun editMessage(messageId: Int, text: String) {
        Methods.editMessageText(ctx.chatId(), messageId, text)
            .setParseMode(ParseMode.HTML)
            .disableWebPagePreview()
            .call(ctx.sender)
    }

    protected fun deleteMessageAsync(messageId: Int) {
        ctx.deleteMessage()
            .setMessageId(messageId)
            .callAsync(ctx.sender)
    }

    protected fun localizedString(key: String) =
        Localization.localizedString(key, languageCode)
}
