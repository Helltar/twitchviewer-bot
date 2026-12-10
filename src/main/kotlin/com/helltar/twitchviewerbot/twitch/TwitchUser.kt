package com.helltar.twitchviewerbot.twitch

/** A Twitch account: [id] stays the same across renames, [login] is its current name. */
data class TwitchUser(val id: String, val login: String)
