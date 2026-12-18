package com.aura.agent.agent

/**
 * How much the model thinks before it answers: Off, Medium, High or Ultra (and CoreCode, switched on apart from these). The level sets the provider's own thinking setting where the
 * provider has one (reasoning effort, a thinking budget), tells the model how to approach the work, and sets how many fix attempts for
 * builds and checks it gets. How many steps a task may take is no longer a choice: every level has a generous limit that only stops runaway loops.
 */
enum class ThinkMode(
    val id: String,
    val label: String,
    val blurb: String,
    /** value for the provider's reasoning_effort, or null to leave the provider default */
    val effort: String?,
    /** tokens the model may spend thinking, for providers that take a budget (Claude, Gemini); 0 = no thinking */
    val budget: Int,
    /** a safety limit against runaway loops, not something the user picks */
    val steps: Int,
    /** fix attempts for builds and checks before the agent must stop and report */
    val verify: Int,
    /** failed steps in a row before the run is stopped */
    val streak: Int,
    /** run the auto-check (build/typecheck) after code changes */
    val autoVerify: Boolean,
    val prompt: String,
) {
    OFF(
        "off", "Off", "No extra thinking. Fast, short answers.", null, 0, 60, 4, 4, false,
        "Thinking is off. Be quick and direct: answer briefly, use as few tool calls as possible and skip optional checks.",
    ),
    MEDIUM(
        "medium", "Medium", "Thinks step by step before it answers.", "medium", 4_096, 80, 6, 8, true,
        "Thinking: medium. Before you act, think through the task step by step, then answer or use your tools.",
    ),
    HIGH(
        "high", "High", "Thinks harder, double-checks, tries more fixes.", "high", 12_000, 120, 9, 10, true,
        "Thinking: high. Think carefully and step by step before you act. Consider edge cases, check your reasoning and double-check your result before you answer.",
    ),
    ULTRA(
        "ultra", "Ultra", "Deepest thinking. Plans, verifies everything, keeps going until it is done.", "high", 32_000, 200, 20, 15, true,
        "Thinking: ultra. Think as deeply as the task needs. Start with a plan, reason step by step, use delegate for investigation, verify every result and review your own work. When something fails, try a different approach each time until the task is truly done or you are certain it is blocked.",
    ),
    /**
     * CoreCode, the most precise way to write code: the deepest thinking, no step limit (the work decides how long it takes) but hard
     * brakes against loops ([CoreGuard]: 3 tries per error, 5 failed checks per task), a strict engineering method, rollback of changes
     * that break things, and an honest report. Not an effort level the user picks in the row: it is switched on in the model sheet and
     * used while the model in use can do it ([CoreCode]). Saved as "corecode"; "forge" is its old name.
     */
    CORE(
        "corecode", "CoreCode", "Maximum precision for code. It plans for edge cases, proves every change with the real build and tests, rolls back changes that break things, never loops and reports honestly.", "high", 32_000, Int.MAX_VALUE, CoreGuard.FAILS, 30, true,
        "Thinking: ultra. Think as deeply as the task needs, reason step by step, verify every result and review your own work.\n\n" + CoreCode.PROMPT,
    ),
    /**
     * Core Killer (deep logic and bug destroyer): the strictest level the user can pick in the row. Root-cause analysis in three
     * layers, a dry run of inputs and edge cases, a line-by-line self-audit, the 2-strike rule ([CoreGuard] rolls every changed file
     * back to its last good version when one error fails twice) and zero assumptions. It runs with any model; its guard works on
     * the phone and on the sandbox.
     */
    KILLER(
        "killer", "Core Killer", "Deep logic and bug destroyer. Root cause first, dry runs every edge case, audits each line, rolls back after two failed tries and never assumes.", "high", 32_000, Int.MAX_VALUE, CoreGuard.FAILS, 30, true,
        "Thinking: ultra. Think as deeply as the task needs, reason step by step, verify every result and review your own work.\n\n" + CoreCode.KILLER_PROMPT,
    );

    /** whether this level asks the model to reason at all */
    val thinks get() = this != OFF

    companion object {
        /** the default for new installs */
        val DEFAULT = HIGH

        /** the levels the user picks from in the effort row (Core Killer is the strictest); CoreCode has its own switch */
        val PICKER = listOf(OFF, MEDIUM, HIGH, ULTRA, KILLER)

        /** Saved choices from before (swift, steady, deep, sage, titan) map to the nearest level. */
        fun fromId(id: String?): ThinkMode = when (id) {
            "off", "swift" -> OFF
            "medium", "steady" -> MEDIUM
            "high", "deep" -> HIGH
            "ultra", "sage", "titan", "forge", "corecode" -> ULTRA
            "killer" -> KILLER
            else -> if (id == null) DEFAULT else DEFAULT
        }

        /** Asked of models that have no thinking setting of their own: reason inside think tags, which the app folds into the Thinking card. */
        const val TAG_PROMPT = "Write your reasoning first, inside <think> and </think> tags, then give your final answer after the closing tag. Never put the final answer or a tool call inside the think tags."
    }
}
