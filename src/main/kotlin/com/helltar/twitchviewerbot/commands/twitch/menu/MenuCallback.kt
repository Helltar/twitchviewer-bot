package com.helltar.twitchviewerbot.commands.twitch.menu

import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup

data class MenuCallback(
    val action: MenuAction,
    val ownerId: Long,
    val page: Int = 0,
    val live: Boolean = false,
    val channel: String? = null,
    val value: Int? = null // generic numeric payload, e.g. the chosen clip duration for SET_DURATION
) {
    fun serialize(): String =
        listOf(action.code, ownerId, page, if (live) 1 else 0, channel ?: NO_CHANNEL, value ?: NO_VALUE)
            .joinToString(" ")

    companion object {
        private const val NO_CHANNEL = "-"
        private const val NO_VALUE = "-"
        private val WHITESPACE = "\\s+".toRegex()

        // looser than a login of today, or a channel listed under a name no longer accepted could not be deleted
        private val CHANNEL = "[a-zA-Z0-9_]{1,25}".toRegex()

        /**
         * Null for data that is not a callback. The data comes from the user's client, which may send anything
         * it likes, so the channel is checked here: it goes into links and lookups further on.
         */
        fun parse(data: String): MenuCallback? {
            val parts = data.trim().split(WHITESPACE)
            val action = parts.getOrNull(0)?.let { MenuAction.fromCode(it) } ?: return null
            val ownerId = parts.getOrNull(1)?.toLongOrNull() ?: return null
            val page = parts.getOrNull(2)?.toIntOrNull() ?: 0
            val live = parts.getOrNull(3) == "1"
            val channel = parts.getOrNull(4)?.takeIf { it != NO_CHANNEL }
            val value = parts.getOrNull(5)?.toIntOrNull()

            if (channel != null && !channel.matches(CHANNEL))
                return null

            return MenuCallback(action, ownerId, page, live, channel, value)
        }

        /** Whose menu [markup] is, by its own buttons; null when it is no menu. */
        fun ownerOf(markup: InlineKeyboardMarkup?): Long? =
            markup?.keyboard?.asSequence()
                ?.flatten()
                ?.firstNotNullOfOrNull { button -> button.callbackData?.let { parse(it) } }
                ?.ownerId
    }
}
