package com.music.bitchord.data.discord

/**
 * Lyner's own Discord application, shared by every presence path: the login
 * (gateway) one, the Discord app on the phone, and the desktop socket.
 *
 * Discord reads more off this id than the code suggests. Local connections
 * title the activity with the application's registered name, and an activity
 * with no `large_image` shows the application's icon. Both come from the
 * developer portal entry, so the name there has to stay "Lyner".
 *
 * It replaced BitChord's id (1543679166967193620), which made some Discord
 * surfaces read "Listening to BitChord".
 */
object DiscordApplication {
    const val ID = "1579224455886938203"
}
