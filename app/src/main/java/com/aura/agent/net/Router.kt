package com.aura.agent.net

import com.aura.agent.data.Provider
import com.aura.agent.data.Store
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Keeps requests to one provider at least 60/rpm seconds apart, shared by every chat and sub-agent. */
object RateLimiter {
    private val next = ConcurrentHashMap<String, Long>()
    private val mutex = Mutex()

    fun rpmFor(p: Provider): Int = if (p.rpm > 0) p.rpm else when {
        "generativelanguage.googleapis.com" in p.baseUrl -> 10
        "integrate.api.nvidia.com" in p.baseUrl -> 30
        "api.groq.com" in p.baseUrl -> 25
        "pollinations.ai" in p.baseUrl -> 6
        else -> 0   // unknown host: no throttling
    }

    suspend fun acquire(p: Provider) {
        Quota.request(p)
        val rpm = rpmFor(p)
        if (rpm <= 0) return
        val gap = 60_000L / rpm
        val wait = mutex.withLock {
            val now = System.currentTimeMillis()
            val start = maxOf(now, next[p.id] ?: 0L)
            next[p.id] = start + gap
            start - now
        }
        if (wait > 0) delay(wait)
    }

    fun reset() = next.clear()
}

/** Providers (and models) that recently said "busy" or "not allowed" are skipped for a while in Auto mode. */
object Cooldowns {
    private val until = ConcurrentHashMap<String, Long>()
    fun key(p: Provider, model: String) = p.id + "|" + model
    private val fails = ConcurrentHashMap<String, Int>()
    fun mark(key: String, ms: Long) { until[key] = System.currentTimeMillis() + ms }
    /** A provider that keeps failing is left alone for longer each time: 15s, 30s, 1m ... up to 1h. A hint from the provider (Retry-After) is never shortened. Returns the pause in ms. */
    fun markFailure(key: String, hintMs: Long = 0): Long {
        val n = fails.merge(key, 1, Int::plus) ?: 1
        val ms = maxOf(hintMs, minOf(15_000L shl (n - 1).coerceAtMost(8), 3_600_000L))
        mark(key, ms); return ms
    }
    fun succeeded(key: String) { fails.remove(key); until.remove(key) }
    fun failures(key: String): Int = fails[key] ?: 0
    fun remaining(key: String): Long = ((until[key] ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0)
    fun reset() { until.clear(); fails.clear() }
}

/** What each provider has been asked today, counted on the phone only (no tokens, no network). Free tiers have per-minute and per-day limits; this shows how close a provider is. */
object Quota {
    class Snap(val lastMinute: Int, val today: Int, val tokensToday: Long)
    private class Count { val recent = java.util.ArrayDeque<Long>(); var day = -1L; var today = 0; var tokens = 0L }
    private val counts = ConcurrentHashMap<String, Count>()
    @Volatile var clock: () -> Long = { System.currentTimeMillis() }
    private fun dayOf(t: Long) = t / 86_400_000L   // UTC day, which is when most free tiers reset

    private fun roll(c: Count, now: Long) {
        if (c.day != dayOf(now)) { c.day = dayOf(now); c.today = 0; c.tokens = 0 }
        while (true) { val f = c.recent.peekFirst() ?: break; if (now - f > 60_000L) c.recent.pollFirst() else break }
    }
    fun request(p: Provider) { val now = clock(); val c = counts.getOrPut(p.id) { Count() }; synchronized(c) { roll(c, now); c.recent.addLast(now); c.today++ } }
    fun tokens(p: Provider, n: Int) { val now = clock(); val c = counts.getOrPut(p.id) { Count() }; synchronized(c) { roll(c, now); c.tokens += n } }
    fun snapshot(p: Provider): Snap { val now = clock(); val c = counts.getOrPut(p.id) { Count() }; return synchronized(c) { roll(c, now); Snap(c.recent.size, c.today, c.tokens) } }
    fun reset() = counts.clear()
}

object LlmRouter {
    class Hooks(
        val onSwitch: suspend (String) -> Unit = {},
        val onWait: suspend (Int) -> Unit = {},
        /** the provider's own count of the prompt tokens of the request that just ran */
        val onUsage: (Int) -> Unit = {},
        /** what each answer cost in tokens, with the provider and model that served it */
        val onTokens: (Provider, String, Tokens) -> Unit = { _, _, _ -> },
        /** the model's reasoning as it streams, and Claude's signature for it */
        val onThinking: (String) -> Unit = {},
        val onThinkSig: (String) -> Unit = {},
        /** the user's sandbox/codespace client when AI calls should run through its terminal; null (or a throw) means call the provider directly */
        val terminal: (suspend () -> TerminalLink?)? = null,
        /** Auto mode only: what kind of request the router saw (heavy work goes to the strongest model, quick ones to the fastest) */
        val onRoute: (IntentRouter.Intent) -> Unit = {},
    )

    private fun switchable(e: LlmError) = e.dead || e.code == 0 || e.code in setOf(401, 402, 403, 408, 429) || e.code in 500..599

    /** Pause a failing provider: a rejected key or a removed model for long, anything else for longer each time it fails again. */
    private fun penalize(key: String, e: LlmError) {
        when {
            e.dead -> Cooldowns.mark(key, 24 * 3_600_000L)
            e.code in 401..403 -> Cooldowns.mark(key, 30 * 60_000L)
            e.code == 429 -> Cooldowns.markFailure(key, (e.retryAfterSec ?: 60L) * 1000)
            else -> Cooldowns.markFailure(key)
        }
    }

    private fun cooldownMs(e: LlmError) = when {
        e.code == 429 -> (e.retryAfterSec ?: 60L) * 1000
        e.code in 401..403 -> 30 * 60_000L
        else -> 30_000L
    }

    private fun reason(e: LlmError) = when {
        e.dead -> "it was removed"
        e.code == 402 || Llm.noMoney(e.code, e.message.orEmpty()) -> "its balance or quota is used up"
        e.code == 429 -> "it is rate limited"
        e.code == 401 -> "its key was rejected"
        e.code == 403 -> "it refused this app"
        e.code >= 500 -> "it had a server problem"
        else -> "it did not answer"
    }

    /** Auto mode: the models to try for [ask], in order; a provider's free model comes last, for when its paid one has no balance left */
    fun autoOrder(store: Store, ask: String, before: List<String> = emptyList()): Pair<IntentRouter.Intent, List<Pair<Provider, String>>> {
        val cands = store.candidates(); val deep = store.coreCode.value || store.thinkMode.value.let { it == com.aura.agent.agent.ThinkMode.KILLER || it == com.aura.agent.agent.ThinkMode.ULTRA }
        val intent = IntentRouter.classify(ask, before, deep)
        val order = IntentRouter.route(cands, cands.associate { (p, _) -> p to p.models.filter { ModelGuard.reason(p, it) == null } }, intent)
        return intent to (order + store.freeSpares(order)).distinctBy { it.first.id to it.second }
    }

    /** The models a sandbox task may use, in order: the chosen one first, then what may take over (Auto mode's models, or the backup provider). */
    fun chain(store: Store, lead: Pair<Provider, String>?, ask: String, before: List<String> = emptyList()): List<Pair<Provider, String>> {
        val auto = if (store.autoMode.value) autoOrder(store, ask, before).second else emptyList()
        val first = lead ?: auto.firstOrNull() ?: store.current() ?: return emptyList()
        return (listOf(first) + auto + listOfNotNull(store.fallbackFor(first.first))).distinctBy { it.first.id to it.second }
    }

    /**
     * Normal mode: one provider, waits out a 429 with a countdown.
     * Auto mode (only when the user picked it): a provider that fails with 429, auth, block or server errors before
     * producing text is put on cooldown and the next one is tried, so the chat keeps going.
     */
    suspend fun stream(
        store: Store, system: String, msgs: List<LlmMsg>, tools: List<ToolDef>,
        hooks: Hooks = Hooks(), effort: String? = null, think: com.aura.agent.agent.ThinkMode? = null,
        /** the team lead's own model, when the team in use has one: it takes the place of the chat's model (and of Auto mode's pick) */
        lead: Pair<Provider, String>? = null,
        onText: (String) -> Unit,
    ): List<ToolCall> {
        val auto = store.autoMode.value && lead == null
        var cands = if (lead != null) listOf(lead) else if (auto) store.candidates() else listOfNotNull(store.current())
        // Auto mode: heavy coding and reasoning to the strongest model, quick questions to the fastest, by what the latest message asks
        if (auto && cands.isNotEmpty()) {
            val (intent, order) = msgs.filter { it.role == "user" && !it.content.startsWith("[Summary of") }.map { it.content }.asReversed().let { autoOrder(store, it.firstOrNull().orEmpty(), it.drop(1)) }
            cands = order
            hooks.onRoute(intent)
        }
        if (cands.isEmpty()) throw LlmError("No model selected. Open Settings, add a provider and pick a model.")
        if (!auto) cands[0].let { (p, m) -> ModelGuard.reason(p, m)?.let { throw LlmError(ModelGuard.warning(p, m, it), 400) } }
        // a chosen backup provider: the same switching as Auto mode, but only between the primary and its backup
        if (!auto) store.fallbackFor(cands[0].first)?.let { cands = cands + it }
        if (!auto && cands.size == 1) return Llm.stream(cands[0].first, cands[0].second, ModelIdentity.swap(system, cands[0].first.name, cands[0].second), msgs, tools, onText, 3, hooks.onWait, effort, hooks.onUsage, { Quota.tokens(cands[0].first, it.prompt + it.completion); hooks.onTokens(cands[0].first, cands[0].second, it) }, think, hooks.onThinking, hooks.onThinkSig, hooks.terminal)

        val ready = cands.filter { Cooldowns.remaining(Cooldowns.key(it.first, it.second)) == 0L }
        val cooling = cands.filter { Cooldowns.remaining(Cooldowns.key(it.first, it.second)) > 0 }.sortedBy { Cooldowns.remaining(Cooldowns.key(it.first, it.second)) }
        val queue = ready + cooling.take(1)
        var emitted = false
        var lastErr: Exception? = null
        var why = ""; var gone = ""
        var refused = emptySet<String>()   // providers that rejected the key: their other models would too
        for ((i, c) in queue.withIndex()) {
            if (c.first.id in refused) continue
            val key = Cooldowns.key(c.first, c.second)
            val rem = Cooldowns.remaining(key)
            if (rem > 0) for (left in (rem / 1000).toInt().coerceIn(1, 60) downTo 1) { hooks.onWait(left); delay(1000) }
            if (i > 0) hooks.onSwitch("Switched to ${c.second} (${c.first.name}) because $gone $why.")
            try {
                // the model is told its own name, also when Auto mode picked it or it took over from a provider that failed
                val r = Llm.stream(c.first, c.second, ModelIdentity.swap(system, c.first.name, c.second), msgs, tools, { emitted = true; onText(it) }, if (i == queue.lastIndex) 3 else 0, hooks.onWait, effort, hooks.onUsage, { Quota.tokens(c.first, it.prompt + it.completion); hooks.onTokens(c.first, c.second, it) }, think, hooks.onThinking, hooks.onThinkSig, hooks.terminal)
                Cooldowns.succeeded(key)
                return r
            } catch (e: LlmError) {
                if (emitted || !switchable(e)) throw e
                penalize(key, e); lastErr = e; gone = c.second; if (e.code == 401) refused = refused + c.first.id; why = "is not available: " + reason(e).removePrefix("it ")
            } catch (e: IOException) {
                if (emitted) throw e
                Cooldowns.markFailure(key); lastErr = e; gone = c.second; why = "did not answer (network)"
            }
        }
        throw lastErr ?: LlmError("No provider answered.")
    }

    /**
     * A team member's turn: on the member's own model [pick] when it has one. When that model is busy, rate limited, refused or
     * unreachable before it wrote anything, or when the member has no model of its own, the turn goes to the lead's model the
     * usual way, so one member's provider never stops the team.
     */
    suspend fun streamOn(
        store: Store, pick: Pair<Provider, String>?, system: String, msgs: List<LlmMsg>, tools: List<ToolDef>,
        onTokens: (Provider, String, Tokens) -> Unit = { _, _, _ -> }, onSwitch: (String) -> Unit = {},
        lead: Pair<Provider, String>? = null, onText: (String) -> Unit,
    ): List<ToolCall> = streamChain(store, listOfNotNull(pick), system, msgs, tools, onTokens, onSwitch, lead, onText)

    /**
     * A turn on the first model of [chain] that answers: each one is tried once, and one that is busy, rate limited, refused or
     * unreachable before it wrote anything hands the turn to the next (a Company seat: its own model, then its head's). After the
     * chain the turn goes to [lead] (else the chat's model) the usual way, with its retries.
     */
    suspend fun streamChain(
        store: Store, chain: List<Pair<Provider, String>>, system: String, msgs: List<LlmMsg>, tools: List<ToolDef>,
        onTokens: (Provider, String, Tokens) -> Unit = { _, _, _ -> }, onSwitch: (String) -> Unit = {},
        lead: Pair<Provider, String>? = null, onText: (String) -> Unit,
    ): List<ToolCall> {
        val tried = HashSet<String>()
        for ((p, m) in chain) {
            val key = Cooldowns.key(p, m)
            if (!tried.add(key)) continue
            if (Cooldowns.remaining(key) > 0L) { onSwitch("$m is resting after an error"); continue }
            var emitted = false
            try {
                val r = Llm.stream(p, m, system, msgs, tools, { emitted = true; onText(it) }, 1, {}, null, {}, { Quota.tokens(p, it.prompt + it.completion); onTokens(p, m, it) })
                Cooldowns.succeeded(key)
                return r
            } catch (e: LlmError) {
                if (emitted || !switchable(e)) throw e
                penalize(key, e); onSwitch("$m ${reason(e).removePrefix("it ")}")
            } catch (e: IOException) {
                if (emitted) throw e
                Cooldowns.markFailure(key); onSwitch("$m did not answer (network)")
            }
        }
        return stream(store, system, msgs, tools, Hooks(onTokens = onTokens), lead = lead, onText = onText)
    }
}
