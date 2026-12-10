package com.aura.agent.agent

/** The self-healing loop: a failed tool call goes back to the model with a short instruction to diagnose and fix it, up to [max] times. */
object SelfHeal {
    fun note(attempt: Int, max: Int): String =
        "\n\n[Self-heal $attempt/$max] This failed. Read the error above, find the real cause (wrong command or path, missing package, bad arguments, a bug in the code, an API that needs another format), fix that cause and run it again. " +
            if (attempt >= max) "This is the last automatic retry: if it fails again, change the approach or tell the user exactly what blocks you." else "Do not repeat the identical call."
}
