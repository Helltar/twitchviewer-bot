package com.helltar.twitchviewerbot.commands.twitch.menu

import com.helltar.twitchviewerbot.Localization
import com.helltar.twitchviewerbot.Localization.localizedString
import com.helltar.twitchviewerbot.bot.BotDependencies
import com.helltar.twitchviewerbot.coroutines.runCatchingPreservingCancellation
import com.helltar.twitchviewerbot.database.dao.userChannelsDao
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow
import java.util.concurrent.ConcurrentHashMap

val CLIP_DURATION_PRESETS = listOf(15, 30, 45, 60, 120)

private class CachedLiveLogins(val asked: Set<String>, val logins: Set<String>, val expiresAt: Long)

/** What one step of the menu shows: the message text and the keyboard under it. */
class MenuScreen(val text: String, val markup: InlineKeyboardMarkup)

class ChannelMenu(
    private val dependencies: BotDependencies,
    private val ownerId: Long,
    private val languageCode: String?
) {
    private companion object {
        const val CHANNELS_PER_PAGE = 8
        const val CHANNELS_PER_ROW = 2
        const val DURATIONS_PER_ROW = 3

        const val STYLE_DEFAULT = ""
        const val STYLE_PRIMARY = "primary"
        const val STYLE_SUCCESS = "success"
        const val STYLE_DANGER = "danger"

        const val ICON_PREV_PAGE = "⬅️"
        const val ICON_NEXT_PAGE = "➡️"
        const val ICON_NOTIFY = "🔔"

        // live status is cached per owner so paging/back/delete within one menu
        // session reuse a single Twitch lookup instead of querying on every click
        const val LIVE_CACHE_TTL_MS = 30_000L
        val liveCache = ConcurrentHashMap<Long, CachedLiveLogins>()
    }

    suspend fun main(page: Int = 0): MenuScreen {
        val channels = userChannelsDao.list(ownerId)
        val notifying = userChannelsDao.notifying(ownerId)
        val liveLogins = fetchLiveLogins(channels)

        // only a lookup that answered can say nobody is live; a failed one just shows no live channels
        val title =
            if (liveLogins != null && liveLogins.isEmpty() && channels.isNotEmpty())
                label(Localization.TITLE_NOBODY_LIVE)
            else
                label(Localization.TITLE_CHOOSE_CHANNEL_OR_ACTION)

        return MenuScreen(title, mainMarkup(channels, notifying, liveLogins.orEmpty(), page))
    }

    /** Null when Twitch could not be asked. */
    suspend fun isLive(channel: String): Boolean? =
        fetchLiveLogins(userChannelsDao.list(ownerId))?.contains(channel.lowercase())

    private fun mainMarkup(channels: List<String>, notifying: Set<String>, liveLogins: Set<String>, page: Int): InlineKeyboardMarkup {
        val keyboard = InlineKeyboardMarkup.builder()

        val pages = channels.sortedByDescending { it.lowercase() in liveLogins }.chunked(CHANNELS_PER_PAGE)

        if (pages.isEmpty())
            return keyboard.keyboardRow(InlineKeyboardRow(closeButton())).build()

        val currentPage = page.coerceIn(0, pages.lastIndex)

        pages[currentPage]
            .map { channel ->
                val live = channel.lowercase() in liveLogins
                button(
                    if (channel in notifying) "$ICON_NOTIFY $channel" else channel,
                    MenuAction.OPEN_CHANNEL,
                    channel,
                    live,
                    currentPage,
                    if (live) STYLE_SUCCESS else STYLE_DEFAULT
                )
            }
            .chunked(CHANNELS_PER_ROW)
            .forEach { row -> keyboard.keyboardRow(InlineKeyboardRow(row)) }

        navigationRow(currentPage, pages.lastIndex)?.let { keyboard.keyboardRow(it) }

        if (liveLogins.isNotEmpty()) {
            keyboard.keyboardRow(
                InlineKeyboardRow(
                    button(
                        label(Localization.BTN_RECORD_ALL),
                        MenuAction.CLIP_ALL,
                        page = currentPage,
                        style = STYLE_PRIMARY
                    ),
                    button(
                        label(Localization.BTN_CAPTURE_ALL),
                        MenuAction.SCREENSHOT_ALL,
                        page = currentPage,
                        style = STYLE_PRIMARY
                    )
                )
            )
        }

        keyboard.keyboardRow(
            InlineKeyboardRow(button(label(Localization.BTN_SETTINGS), MenuAction.OPEN_SETTINGS, page = currentPage))
        )

        return keyboard.keyboardRow(InlineKeyboardRow(closeButton())).build()
    }

    fun settingsMarkup(currentDuration: Int, page: Int): InlineKeyboardMarkup {
        val keyboard = InlineKeyboardMarkup.builder()

        CLIP_DURATION_PRESETS
            .map { duration ->
                val selected = duration == currentDuration
                button(
                    if (selected) "✅ ${duration}s" else "${duration}s",
                    MenuAction.SET_DURATION,
                    page = page,
                    value = duration,
                    style = if (selected) STYLE_SUCCESS else STYLE_DEFAULT
                )
            }
            .chunked(DURATIONS_PER_ROW)
            .forEach { row -> keyboard.keyboardRow(InlineKeyboardRow(row)) }

        return keyboard
            .keyboardRow(
                InlineKeyboardRow(
                    button(label(Localization.BTN_BACK), MenuAction.BACK, page = page),
                    closeButton()
                )
            )
            .build()
    }

    fun channelMarkup(channel: String, live: Boolean, notify: Boolean, page: Int): InlineKeyboardMarkup {
        val keyboard = InlineKeyboardMarkup.builder()

        if (live)
            keyboard.keyboardRow(clipRow(channel, page))

        keyboard.keyboardRow(InlineKeyboardRow(notifyButton(channel, notify, MenuAction.NOTIFY, live, page)))

        return keyboard
            .keyboardRow(
                InlineKeyboardRow(
                    button(label(Localization.BTN_BACK), MenuAction.BACK, page = page),
                    button(label(Localization.BTN_CLOSE_LIST), MenuAction.CLOSE),
                    button(
                        label(Localization.BTN_DELETE),
                        MenuAction.DELETE_CHANNEL,
                        channel,
                        page = page,
                        style = STYLE_DANGER
                    )
                )
            )
            .build()
    }

    /** The buttons under a "went live" notification: clips of the stream and a way to mute the channel. */
    fun notificationMarkup(channel: String, notify: Boolean): InlineKeyboardMarkup =
        InlineKeyboardMarkup.builder()
            .keyboardRow(clipRow(channel, page = 0))
            .keyboardRow(InlineKeyboardRow(notifyButton(channel, notify, MenuAction.NOTIFY_FROM_ALERT)))
            .build()

    private fun clipRow(channel: String, page: Int) =
        InlineKeyboardRow(
            button(label(Localization.BTN_SHORT_CLIP), MenuAction.CLIP_ONE, channel, page = page, style = STYLE_PRIMARY),
            button(label(Localization.BTN_AUDIO_CLIP), MenuAction.CLIP_AUDIO_ONE, channel, page = page, style = STYLE_PRIMARY)
        )

    // the button shows the current state, the way the chosen clip length is marked, and a press switches
    // it. it carries the state it switches to, so a second press of a stale button does no harm
    private fun notifyButton(channel: String, notify: Boolean, action: MenuAction, live: Boolean = false, page: Int = 0) =
        if (notify)
            button(label(Localization.BTN_NOTIFICATIONS_ON), action, channel, live, page, STYLE_SUCCESS, value = 0)
        else
            button(label(Localization.BTN_NOTIFICATIONS_OFF), action, channel, live, page, value = 1)

    // null when twitch could not be asked, so the caller can tell "nobody is live" from "unknown"
    private fun fetchLiveLogins(channels: List<String>): Set<String>? {
        val now = System.currentTimeMillis()
        val asked = channels.mapTo(HashSet()) { it.lowercase() }

        // the list may have changed since: a channel added was never asked about, a deleted one no longer counts
        liveCache[ownerId]?.let { cached ->
            if (now < cached.expiresAt && cached.asked.containsAll(asked)) return cached.logins intersect asked
        }

        val streams =
            runCatchingPreservingCancellation { dependencies.twitchService.fetchActiveStreams(channels) }
                .getOrElse { return null }

        val logins = streams.mapTo(mutableSetOf()) { it.login.lowercase() }
        liveCache.values.removeIf { it.expiresAt < now }
        liveCache[ownerId] = CachedLiveLogins(asked, logins, now + LIVE_CACHE_TTL_MS)

        return logins
    }

    private fun navigationRow(currentPage: Int, lastPage: Int): InlineKeyboardRow? {
        val buttons =
            buildList {
                if (currentPage > 0) add(button(ICON_PREV_PAGE, MenuAction.PAGE, page = currentPage - 1))
                if (currentPage < lastPage) add(button(ICON_NEXT_PAGE, MenuAction.PAGE, page = currentPage + 1))
            }

        return if (buttons.isEmpty()) null else InlineKeyboardRow(buttons)
    }

    private fun closeButton(): InlineKeyboardButton =
        button(label(Localization.BTN_CLOSE_LIST), MenuAction.CLOSE)

    private fun button(
        text: String,
        action: MenuAction,
        channel: String? = null,
        live: Boolean = false,
        page: Int = 0,
        style: String = STYLE_DEFAULT,
        value: Int? = null
    ): InlineKeyboardButton {
        val callbackData = MenuCallback(action, ownerId, page, live, channel, value).serialize()
        return InlineKeyboardButton.builder().text(text).style(style).callbackData(callbackData).build()
    }

    private fun label(key: String): String =
        localizedString(key, languageCode)
}
