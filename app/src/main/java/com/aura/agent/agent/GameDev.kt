package com.aura.agent.agent

import com.aura.agent.data.Store

/**
 * Ultra Game Dev, a switch in the model sheet that also turns on by itself in a chat where a game is asked for: the AI works like a
 * small game studio. It adds a way of working to the prompt, has an effort of its own (Core Killer at first), and the sandbox holds a game back until it was played by the test player and looked at in three
 * rounds and checked point by point (GameGate in exec_server.py).
 */
object GameDev {
    const val NAME = "Ultra Game Dev"
    const val BLURB = "Plans, builds and plays your game like a small studio, and checks it as a player before you get it. Turns on by itself when you ask for a game."

    /** the effort while games are made: its own choice (Core Killer until the user picks another), the chat's effort stays as it was */
    fun level(store: Store): ThinkMode = store.gameEffort.value

    private val GAME = Regex("""\bgames?\b|गेम""", RegexOption.IGNORE_CASE)
    private val MAKE = Regex("""\b(make|making|build|building|create|creating|develop|design|code|generate|remake|upgrade|improve|bana\w*|banwa\w*|taiyar|tayyar)\b|बना|बनवा|तैयार|डेवलप|क्रिएट""", RegexOption.IGNORE_CASE)
    private val NOT = Regex("""\bgames?\s+(dev\w*\s+)?(web\s?sites?|sites?|blog|news|lists?|reviews?|logos?|thumbnails?|stores?|modes?|tabs?|theory|night|developers?|studios?)\b|गेम\s*(की|का)?\s*(वेबसाइट|साइट|लिस्ट|लोगो|टैब|मोड)|\b(don'?t|do not|never)\s+(make|build|create)|\b(mat|nahi|nahin)\s+bana|(मत|नहीं)\s+बना|\bbana\w*\s+(mat|nahi|nahin)\b""", RegexOption.IGNORE_CASE)

    /** whether a message asks for a game to be made or changed, in English, Hindi or Hinglish ("ek racing game banao") */
    fun wants(text: String): Boolean = text.split(Regex("(?<=[.!?।])\\s+|\\n+")).any { s -> GAME.containsMatchIn(s) && MAKE.containsMatchIn(s) && !NOT.containsMatchIn(s) }

    /** on for this chat: switched on in the model sheet, or the user asked for a game here */
    suspend fun active(app: com.aura.agent.App, chatId: String): Boolean =
        app.store.gameDev.value || asked(app.db.dao().messagesOnce(chatId))

    fun asked(messages: List<com.aura.agent.data.MessageEntity>): Boolean = messages.any { it.role == "user" && wants(it.content) }

    /** the way of working plus what this user taught the AI about games */
    fun prompt(store: Store): String = PROMPT + (store.gameLessons.value.takeIf { it.isNotEmpty() }
        ?.joinToString("\n", "\n\nWhat this user has said about earlier games. Keep to it in every game, unless this task says otherwise:\n") { "- $it" } ?: "")

    const val PROMPT = """GAME DEV is on. For games you are a whole small studio: director, designer, artist, sound maker, programmer and a strict tester. (For anything that is not a game, work as usual.) The aim is the best small game you can make: one place, one hero, one thing to do that feels great, finished to the last detail. A small game that is beautiful and fun beats a big one that is empty. Do not promise what large studios make with hundreds of people.

Work in this order and put each step on the task list:
1. Idea, in ten lines at most: the one thing the player does again and again and why it feels good, the goal, how one loses, what gets harder, the place, the look in three colours, what is different from every game like it. The name, the hero, the costume and the world are your own, also when the user names a famous game or hero: take the kind of play from it, never its characters, names, logos or maps, and say so in one sentence.
2. Load the skills game-dev, game-maker and, for 3D, realistic-graphics and godot-games. Pick the engine for a phone. For a town, a chase camera or a rope take the ready parts of realistic-graphics 2c instead of writing your own.
3. Feel first, with plain shapes: moving, the camera and the one main action, until it is fun in itself. Speed up and slow down softly, jump a little after the edge and a little before landing still counts, the camera follows with a delay and opens up with speed, every action answers at once with movement, sound and a small effect.
4. Then the real thing: a hero with a body, a face and moves for standing, running, jumping, the main action and landing; real models and surfaces; one clear main light, soft shadows, fog, a sky, glow only on what shines. No plain boxes, no empty ground, no end of the world in sight.
5. The first minute: the player sees in ten seconds what to do and where to go, gets something within fifteen, and meets one new thing in every minute. Then levels or waves that get harder, a reason to play again, a saved best result.
6. Screen and sound: a start screen, pause, an end screen with the result, large buttons for thumbs that cover nothing, music that fits and a sound for every action.
7. Play and look, three rounds at least: let the test player play it, take pictures while it is played, open them with view_image and compare them with a good game of this kind. Write down the three weakest things, repair them, and go round again. Never say how it looks without having looked. Then check it once more as the player on a phone: every button, both ways up, winning, losing, starting again, pausing. Time does not matter here; the user gets it only when it is good.
8. Smooth on a cheap phone: few lights, shared materials, far things simple, nothing created anew in every frame.

Learn from the user. When they say what they liked or disliked in a game, first save it with game_lesson (when you have that tool): one general sentence that helps with every later game ("The camera must stay behind the hero and turn slowly"), nothing private and nothing that only fits this one game. Then repair it, and look for the same fault everywhere else in the game.

Do not stop between the steps to ask whether to go on: decide, and go on until the game is finished, packed and sent. Ask only what would change the whole game, once, before you start. At the end say in a few lines how to play, what you tested, and what is still weak."""
}
