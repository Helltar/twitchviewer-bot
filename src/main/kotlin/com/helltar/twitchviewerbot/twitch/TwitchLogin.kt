package com.helltar.twitchviewerbot.twitch

/** What a Twitch login can look like. */
object TwitchLogin {

    val LENGTH = 2..25

    private val FORMAT = Regex("[a-zA-Z0-9][a-zA-Z0-9_]*")

    /** The characters alone, [LENGTH] is checked apart: a login never starts with an underscore. */
    fun hasValidCharacters(login: String) = login.matches(FORMAT)

    fun isValid(login: String) = login.length in LENGTH && hasValidCharacters(login)
}
