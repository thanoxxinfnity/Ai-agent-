package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.AiTeam
import com.aura.agent.data.Store
import com.aura.agent.net.IntentRouter
import com.aura.agent.net.ModelGuard

/**
 * Code Forge: the strongest way Aura writes code. Switched on in the model sheet, it works with the top models (Fable, Opus and the
 * like: whatever looks strongest from its id) and then the AI has no step limit, thinks as deeply as it can, follows a strict
 * engineering method and reviews its own changes before it gives the final answer. With a weaker model the chat keeps its usual effort.
 */
object CodeForge {
    const val NAME = "Code Forge"
    /** how strong a model must look (IntentRouter.strength) to run Code Forge: Fable, Opus, GPT-5, o3, Sonnet, Pro and R1 class models */
    const val MIN_STRENGTH = 14
    /** reviews of its own changes per task: a second one only when the first review led to more changes */
    const val MAX_REVIEWS = 2

    fun supports(model: String): Boolean = model.isNotBlank() && IntentRouter.strength(model) >= MIN_STRENGTH

    /** the model the work runs on: the team lead's own, else the chat's; in Auto mode the strongest one (heavy work goes there) */
    fun model(store: Store, team: AiTeam?): String? {
        Teams.leadOf(team, store)?.let { return it.second }
        if (store.autoMode.value) {
            return store.providers.value.flatMap { p -> p.models.filter { ModelGuard.reason(p, it) == null } }.maxByOrNull { IntentRouter.strength(it) }
        }
        return store.current()?.second
    }

    fun available(store: Store, team: AiTeam?): Boolean = model(store, team)?.let(::supports) == true

    /** switched on and the model in use can do it */
    fun on(store: Store, team: AiTeam?): Boolean = store.codeForge.value && available(store, team)

    fun on(app: App): Boolean = on(app.store, Teams.active(app))

    /** the effort a run uses: Code Forge while it is on, else the level the user picked */
    fun mode(app: App): ThinkMode = if (on(app)) ThinkMode.FORGE else app.store.thinkMode.value

    val PROMPT = """
CODE FORGE is on: the user wants the strongest, most careful coding you can do. There is no step limit: take as many steps as the work needs, and stop only when the code works or you are certain it is blocked (then say exactly what blocks it).
How you work:
1. Understand first. Read the code that is involved before you change it; never guess what a file contains or how an API works. Find how the project builds, runs and tests, and follow its style, structure and conventions.
2. Plan. For anything bigger than a small fix, write a short plan and keep it as a task list (task_create, task_update): one task per real step, marked done only when it is checked.
3. Build in small, complete steps. Real code only: no placeholders, no TODOs, no stubbed or pretend functions, no invented packages, APIs or options. Handle errors, empty and null input, limits and edge cases. Keep secrets out of code and logs.
4. Prove it works. After each meaningful change, build or compile and run the tests; add tests for new behaviour where the project has tests; run the program, page or command and look at the real output where you can. Read every error in full and fix its root cause. Never hide a failure: no skipped or weakened tests, no swallowed exceptions, no disabled checks.
5. Review before you finish, like a strict senior reviewer. Re-read every change (the whole diff): logic, off-by-one errors, wrong conditions, races, leaks, missing error handling, broken callers and security. Fix what you find and check again.
6. Use delegate for research in parallel; in an AI team, give a member the review.
7. Finish with what you changed, how you checked it (the commands you ran and their results) and anything still open. Never say something works when you did not check it.
""".trim()

    /** sent once the AI says it is done after changing code: it reviews its own changes before the final answer */
    const val REVIEW = "[Code Forge review] Before your final answer, review every change you made in this task as a strict senior reviewer: re-read each changed file or the diff, check the logic, edge cases, error handling and every caller, and make sure it builds and the tests pass. If you find a bug, fix it and check again. If everything is right, give the final answer and say how you checked it."
}
