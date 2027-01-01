package com.aura.agent.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class Provider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String = "",
    /** "chat" = /chat/completions, "responses" = /responses */
    val wire: String = "chat",
    val modelsUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val models: List<String> = emptyList(),
    val defaultModel: String = "",
    /** models the provider says are free, and whether it gave price information at all */
    val free: List<String> = emptyList(),
    val priced: Boolean = false,
    /** each model's own context window in tokens, where the provider lists it */
    val contexts: Map<String, Int> = emptyMap(),
    /** price per million tokens as [input, output] in US dollars, for the models whose provider lists prices */
    val prices: Map<String, List<Double>> = emptyMap(),
    /** id of the provider to switch to when this one is rate limited or down; "" = none */
    val fallbackId: String = "",
    /** requests per minute this provider allows; 0 = Zauric's built-in default for known hosts */
    val rpm: Int = 0,
    /** "auto" sends the reasoning level only to hosts known to accept it; "on" always; "off" never */
    val reasoning: String = "auto",
    /** model id -> why it cannot be used for normal chat (live/WebSocket only, speech, embeddings ...) */
    val blocked: Map<String, String> = emptyMap(),
    /** models the provider has that the user did not choose: only the provider's own screen shows them */
    val skipped: List<String> = emptyList(),
    /** how the models were chosen: "all", "free", "paid" (a refreshed list is chosen the same way again), or one by one:
     *  "free-own" and "paid-own" = some of the free or paid ones, "own" = some of all */
    val pick: String = "all",
)

/** Which models of a provider are used: everything else in the app only sees Provider.models. */
object ModelPick {
    /** the models of [usable] that [pick] leaves out; null when the provider does not say enough for this choice, or nothing would be left */
    fun off(usable: List<String>, free: Collection<String>, priced: Boolean, pick: String): Set<String>? = when (pick) {
        "all" -> emptySet()
        "free" -> if (priced) usable.filterNot { it in free }.toSet() else null
        "paid" -> if (priced) usable.filter { it in free }.toSet() else null
        else -> null
    }?.takeIf { it.isEmpty() || it.size < usable.size }

    /** the group a choice was made in: "free", "paid" or "all" */
    fun group(pick: String): String = pick.removeSuffix("-own").takeIf { it == "free" || it == "paid" } ?: "all"

    fun inGroup(m: String, free: Collection<String>, group: String): Boolean = when (group) { "free" -> m in free; "paid" -> m !in free; else -> true }

    /** how the models are chosen after one circle was tapped in [group]: the whole group again, some of it, or something outside it too */
    fun kind(usable: List<String>, free: Collection<String>, group: String, off: Set<String>): String {
        val g = if (usable.any { it !in off && !inGroup(it, free, group) }) "all" else group
        val whole = usable.none { it in off && inGroup(it, free, g) }
        return if (g == "all") { if (whole) "all" else "own" } else if (whole) g else "$g-own"
    }

    /** the same choice for a freshly read model list; models that are new stay off when the user chose one by one */
    fun again(list: List<String>, blocked: Map<String, String>, free: Collection<String>, priced: Boolean, pick: String, chosen: Collection<String>): Set<String> {
        val usable = list.filter { (blocked[it] ?: com.aura.agent.net.ModelGuard.heuristic(it)) == null }
        val g = group(pick)
        // some of the free (or paid) ones: a model that changed sides goes, and when none is left the whole group is used, never the other side
        if (pick != g && g != "all" && priced) {
            val keep = usable.filter { it in chosen && inGroup(it, free, g) }
            if (keep.isNotEmpty()) return usable.filterNot { it in keep }.toSet()
            off(usable, free, true, g)?.let { return it }
        }
        return off(usable, free, priced, pick) ?: usable.filterNot { it in chosen }.toSet().takeIf { it.size < usable.size } ?: emptySet()
    }
}

/** This provider with a freshly read list, keeping what the user chose. */
fun Provider.withList(l: com.aura.agent.net.ModelList): Provider {
    val off = ModelPick.again(l.models, l.blocked, l.free, l.priced, pick, models)
    val on = l.models.filterNot { it in off }
    val def = defaultModel.takeIf { it.isNotBlank() && it !in off } ?: on.firstOrNull { it !in l.blocked }.orEmpty()
    return copy(models = (if (defaultModel.isNotBlank() && def == defaultModel) on + def else on).distinct(), skipped = off.toList(), blocked = l.blocked,
        free = l.free.toList(), priced = l.priced, contexts = l.contexts, prices = l.prices, defaultModel = if (defaultModel.isBlank()) "" else def)
}

val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

/** True when [model] belongs under the price filter: "free" = the provider says it is free, "paid" = everything else (including models whose price is not stated), "all" = everything. */
fun Provider.fitsPrice(model: String, filter: String): Boolean = when (filter) {
    "free" -> model in free
    "paid" -> model !in free
    else -> true
}

/** Everything persistent that is small: encrypted at rest. */
class Store(ctx: Context) {
    private val prefs: SharedPreferences = try {
        val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            ctx, "aura_secure", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Throwable) {
        ctx.getSharedPreferences("aura_plain", Context.MODE_PRIVATE)
    }

    private fun s(k: String, d: String = "") = prefs.getString(k, d) ?: d

    private val _providers = MutableStateFlow(
        runCatching { AppJson.decodeFromString<List<Provider>>(s("providers", "[]")) }.getOrDefault(emptyList())
    )
    val providers: StateFlow<List<Provider>> = _providers.asStateFlow()

    private val _activeProvider = MutableStateFlow(s("activeProvider"))
    val activeProvider = _activeProvider.asStateFlow()
    private val _activeModel = MutableStateFlow(s("activeModel"))
    val activeModel = _activeModel.asStateFlow()
    private val _githubToken = MutableStateFlow(s("githubToken"))
    val githubToken = _githubToken.asStateFlow()
    private val _githubUser = MutableStateFlow(s("githubUser"))
    val githubUser = _githubUser.asStateFlow()
    private val _githubClientId = MutableStateFlow(s("githubClientId"))
    val githubClientId = _githubClientId.asStateFlow()
    fun setGithubClientId(v: String) { _githubClientId.value = v.trim(); prefs.edit().putString("githubClientId", v.trim()).apply() }
    private val _csPat = MutableStateFlow(s("codespacePat"))
    val codespacePat = _csPat.asStateFlow()
    private val _csUser = MutableStateFlow(s("codespaceUser"))
    val codespaceUser = _csUser.asStateFlow()
    fun setCodespace(pat: String, user: String) {
        _csPat.value = pat; _csUser.value = user
        prefs.edit().putString("codespacePat", pat).putString("codespaceUser", user).apply()
    }
    /** Name of a codespace this app started and has not stopped yet (crash recovery). */
    var activeCodespace: String
        get() = s("activeCodespace"); set(v) { prefs.edit().putString("activeCodespace", v).apply() }

    private val _guardrails = MutableStateFlow(prefs.getBoolean("guardrails", true))
    val guardrails = _guardrails.asStateFlow()
    fun setGuardrails(v: Boolean) { _guardrails.value = v; prefs.edit().putBoolean("guardrails", v).apply() }
    private val _contextTokens = MutableStateFlow(prefs.getInt("contextTokens", 128_000))
    val contextTokens = _contextTokens.asStateFlow()
    private val _contextExplicit = MutableStateFlow(prefs.contains("contextTokens"))
    /** true once the user picked a context size themselves: that choice then wins over the size the model's list reports */
    val contextExplicit = _contextExplicit.asStateFlow()
    /** [v] > 0 is the user's own choice; 0 goes back to Auto (the model's own window when its provider lists one) */
    fun setContextTokens(v: Int) {
        if (v <= 0) { _contextExplicit.value = false; _contextTokens.value = 128_000; prefs.edit().remove("contextTokens").apply(); return }
        _contextTokens.value = v; _contextExplicit.value = true; prefs.edit().putInt("contextTokens", v).apply()
    }

    // ---- read aloud (Gemini voice): the user's own key, kept only on this device
    private val _voiceKey = MutableStateFlow(s("voiceKey"))
    val voiceKeyOwn = _voiceKey.asStateFlow()
    fun setVoiceKey(k: String) { _voiceKey.value = k.trim(); prefs.edit().putString("voiceKey", k.trim()).apply() }
    private val _voiceName = MutableStateFlow(s("voiceName", "Kore"))
    val voiceNameFlow = _voiceName.asStateFlow()
    fun voiceName(): String = _voiceName.value.ifBlank { "Kore" }
    fun setVoiceName(n: String) { _voiceName.value = n; prefs.edit().putString("voiceName", n).apply() }

    /** The voice key, or the key of the user's own Gemini provider when no separate one was entered. */
    fun voiceKey(): String = _voiceKey.value.ifBlank {
        _providers.value.firstOrNull { "generativelanguage.googleapis.com" in it.baseUrl && it.apiKey.isNotBlank() }?.apiKey.orEmpty()
    }

    private val _thinkMode = MutableStateFlow(com.aura.agent.agent.ThinkMode.fromId(s("thinkMode")))
    val thinkMode = _thinkMode.asStateFlow()
    fun setThinkMode(m: com.aura.agent.agent.ThinkMode) {
        if (m == com.aura.agent.agent.ThinkMode.CORE) { setCoreCode(true); return }   // CoreCode is its own switch, not a level
        _thinkMode.value = m; prefs.edit().putString("thinkMode", m.id).apply()
    }

    /**
     * CoreCode switched on (it works while the model in use is one of the strongest: agent.CoreCode). It was called Code Forge: a choice
     * saved under that name ("codeForge") still counts, and is moved to the new name the first time it changes.
     */
    /** Game Dev ([com.aura.agent.agent.GameDev]): the AI works like a game studio; switched on in the model sheet */
    private val _gameDev = MutableStateFlow(prefs.getBoolean("gameDev", false))
    val gameDev = _gameDev.asStateFlow()
    fun setGameDev(on: Boolean) { _gameDev.value = on; prefs.edit().putBoolean("gameDev", on).apply() }

    /** what the user liked or disliked in games made for them: every later game is made with it in mind (newest last) */
    private val _gameLessons = MutableStateFlow(prefs.getString("gameLessons", "").orEmpty().lines().filter { it.isNotBlank() })
    val gameLessons = _gameLessons.asStateFlow()
    @Synchronized fun addGameLesson(text: String) {
        val t = text.replace(Regex("\\s+"), " ").trim().take(240)
        if (t.length < 8) return
        saveGameLessons(_gameLessons.value.filterNot { it.equals(t, true) } + t)
    }
    @Synchronized fun removeGameLesson(text: String) = saveGameLessons(_gameLessons.value - text)
    private fun saveGameLessons(l: List<String>) { _gameLessons.value = l.takeLast(40); prefs.edit().putString("gameLessons", _gameLessons.value.joinToString("\n")).apply() }

    /** how hard the AI thinks while it makes games: Core Killer until the user picks another level */
    private val _gameEffort = MutableStateFlow(com.aura.agent.agent.ThinkMode.fromId(prefs.getString("gameEffort", "killer")))
    val gameEffort = _gameEffort.asStateFlow()
    fun setGameEffort(m: com.aura.agent.agent.ThinkMode) { _gameEffort.value = m; prefs.edit().putString("gameEffort", m.id).apply() }

    private val _coreCode = MutableStateFlow(if (prefs.contains("coreCode")) prefs.getBoolean("coreCode", false) else prefs.getBoolean("codeForge", false))
    val coreCode = _coreCode.asStateFlow()
    fun setCoreCode(on: Boolean) { _coreCode.value = on; prefs.edit().putBoolean("coreCode", on).remove("codeForge").apply() }

    private val _vercelToken = MutableStateFlow(s("vercelToken"))
    val vercelToken = _vercelToken.asStateFlow()
    private val _vercelUser = MutableStateFlow(s("vercelUser"))
    val vercelUser = _vercelUser.asStateFlow()
    private val _vercelTeam = MutableStateFlow(s("vercelTeam"))
    val vercelTeam = _vercelTeam.asStateFlow()
    fun setVercel(token: String, user: String, team: String) {
        _vercelToken.value = token; _vercelUser.value = user; _vercelTeam.value = team
        prefs.edit().putString("vercelToken", token).putString("vercelUser", user).putString("vercelTeam", team).apply()
    }

    // ---- repository that new chats start with
    private val _pinnedRepo = MutableStateFlow(s("pinnedRepo"))
    val pinnedRepo = _pinnedRepo.asStateFlow()
    fun setPinnedRepo(v: String) { _pinnedRepo.value = v; prefs.edit().putString("pinnedRepo", v).apply() }
    private val _rememberLastRepo = MutableStateFlow(true)
    val rememberLastRepo = _rememberLastRepo.asStateFlow()
    fun setRememberLastRepo(v: Boolean) { _rememberLastRepo.value = v }
    var lastRepo: String
        get() = s("lastRepo"); set(v) { prefs.edit().putString("lastRepo", v).apply() }

    /** The repository a new chat starts with: the pinned one, else the last one used (when that is switched on). */
    fun defaultRepo(): String = _pinnedRepo.value.ifBlank { if (_rememberLastRepo.value) lastRepo else "" }

    private val _theme = MutableStateFlow(s("theme", "system"))
    val theme = _theme.asStateFlow()
    /** new answers appear letter by letter, as if someone were typing them */
    private val _typing = MutableStateFlow(true)
    val typingEffect = _typing.asStateFlow()
    fun setTypingEffect(v: Boolean) { _typing.value = v }
    private val _supaUrl = MutableStateFlow(s("supaUrl", ""))
    val supaUrl = _supaUrl.asStateFlow()
    private val _supaKey = MutableStateFlow(s("supaKey", ""))
    val supaKey = _supaKey.asStateFlow()
    /** Chat backup is off: it caused needless backend traffic. Users' keys and tokens are never uploaded. */
    private val _supaSync = MutableStateFlow(false)
    val supaSync = _supaSync.asStateFlow()

    private val _userSkills = MutableStateFlow(
        runCatching { AppJson.decodeFromString<List<Skill>>(s("userSkills", "[]")) }.getOrDefault(emptyList())
    )
    val userSkills: StateFlow<List<Skill>> = _userSkills.asStateFlow()
    private val _skillsOff = MutableStateFlow(s("skillsOff").split(",").filter { it.isNotBlank() }.toSet())
    val skillsOff: StateFlow<Set<String>> = _skillsOff.asStateFlow()

    /** skills that come with a connection: the 3D studio's skills while a studio is set (the app fills this in) */
    @Volatile var extraSkills: () -> List<Skill> = { emptyList() }
    fun allSkills(): List<Skill> = Skills.builtin + extraSkills() + _userSkills.value
    fun enabledSkills(): List<Skill> = allSkills().filter { it.id !in _skillsOff.value }
    fun setSkillEnabled(id: String, on: Boolean) {
        _skillsOff.value = if (on) _skillsOff.value - id else _skillsOff.value + id
        prefs.edit().putString("skillsOff", _skillsOff.value.joinToString(",")).apply()
    }
    fun upsertSkill(sk: Skill) {
        val cur = _userSkills.value.filterNot { it.id == sk.id || it.name == sk.name }
        _userSkills.value = cur + sk.copy(builtin = false)
        prefs.edit().putString("userSkills", AppJson.encodeToString(_userSkills.value)).apply()
    }
    fun deleteSkill(id: String) {
        _userSkills.value = _userSkills.value.filterNot { it.id == id }
        prefs.edit().putString("userSkills", AppJson.encodeToString(_userSkills.value)).apply()
    }

    var supaAccess: String
        get() = s("supaAccess"); set(v) { prefs.edit().putString("supaAccess", v).apply() }
    var supaRefresh: String
        get() = s("supaRefresh"); set(v) { prefs.edit().putString("supaRefresh", v).apply() }

    /** when the phone last asked for the public settings, successful or not (limits retries while they are missing) */
    var configTriedAt: Long
        get() = prefs.getLong("configTriedAt", 0L); set(v) { prefs.edit().putLong("configTriedAt", v).apply() }
    var configFetchedAt: Long
        get() = prefs.getLong("configFetchedAt", 0L); set(v) { prefs.edit().putLong("configFetchedAt", v).apply() }

    /** test helper */
    fun prefsReset() { prefs.edit().remove("resumeLog").apply() }

    /** True when a background resume is allowed; false after 3 resumes within 5 minutes (a crash loop). */
    fun allowResume(): Boolean {
        val now = System.currentTimeMillis()
        val recent = s("resumeLog").split(",").mapNotNull { it.toLongOrNull() }.filter { now - it < 5 * 60_000L }
        if (recent.size >= 3) { prefs.edit().putString("resumeLog", recent.joinToString(",")).apply(); return false }
        prefs.edit().putString("resumeLog", (recent + now).joinToString(",")).apply()
        return true
    }

    var modelsRefreshedAt: Long
        get() = prefs.getLong("modelsRefreshedAt", 0L); set(v) { prefs.edit().putLong("modelsRefreshedAt", v).apply() }

    fun saveProviders(list: List<Provider>) {
        _providers.value = list
        prefs.edit().putString("providers", AppJson.encodeToString(list)).apply()
    }

    fun upsertProvider(p: Provider) {
        com.aura.agent.net.Llm.resetLearnedWire()   // an edit by the user overrides what was learned
        val cur = _providers.value
        saveProviders(if (cur.any { it.id == p.id }) cur.map { if (it.id == p.id) p else it } else cur + p)
        if (_activeProvider.value.isBlank()) select(p.id, p.defaultModel.ifBlank { p.models.firstOrNull().orEmpty() })
    }

    /** Remember which API style a provider really speaks (learned from its own error messages). */
    fun setWire(providerId: String, wire: String) {
        val cur = _providers.value
        if (cur.none { it.id == providerId && it.wire != wire }) return
        saveProviders(cur.map { if (it.id == providerId) it.copy(wire = wire) else it })
    }

    fun deleteProvider(id: String) {
        saveProviders(_providers.value.filterNot { it.id == id })
        if (_activeProvider.value == id) select("", "")
    }

    private val _autoMode = MutableStateFlow(prefs.getBoolean("autoMode", false))
    /** Opt-in: when the user picks Auto, a busy or limited provider is skipped and the next one is used. */
    val autoMode = _autoMode.asStateFlow()
    fun setAuto(on: Boolean) { _autoMode.value = on; prefs.edit().putBoolean("autoMode", on).apply() }

    /** the backup of a provider (its first usable model), or null when none is set, it was deleted, or it has no usable model */
    fun fallbackFor(p: Provider): Pair<Provider, String>? {
        if (p.fallbackId.isBlank() || p.fallbackId == p.id) return null
        val f = _providers.value.firstOrNull { it.id == p.fallbackId } ?: return null
        val m = listOf(f.defaultModel).plus(f.models).firstOrNull { it.isNotBlank() && com.aura.agent.net.ModelGuard.reason(f, it) == null } ?: return null
        return f to m
    }

    /** Auto mode order: the current choice first, then each other provider's default model. */
    fun candidates(): List<Pair<Provider, String>> {
        val out = ArrayList<Pair<Provider, String>>()
        current()?.takeIf { !onAura() && com.aura.agent.net.ModelGuard.reason(it.first, it.second) == null }?.let { out += it }
        for (p in _providers.value) {
            val m = listOf(p.defaultModel).plus(p.models).firstOrNull { it.isNotBlank() && com.aura.agent.net.ModelGuard.reason(p, it) == null }.orEmpty()
            if (m.isNotBlank() && out.none { it.first.id == p.id }) out += p to m
        }
        // your own providers when there are any: messages meant for them never go to the built-in model unasked
        return out.filter { com.aura.agent.net.ModelGuard.reason(it.first, it.second) == null }.ifEmpty { if (onAura()) listOf(com.aura.agent.net.AuraOne.pair) else emptyList() }
    }

    /** a free model of each provider whose chosen model costs money: with an empty balance there, the free one may still answer */
    fun freeSpares(cands: List<Pair<Provider, String>>): List<Pair<Provider, String>> = cands.mapNotNull { (p, m) ->
        if (m in p.free) null else p.models.firstOrNull { it != m && it in p.free && com.aura.agent.net.ModelGuard.reason(p, it) == null }?.let { p to it }
    }

    fun select(providerId: String, model: String) {
        setAuto(false)
        _activeProvider.value = providerId; _activeModel.value = model
        prefs.edit().putString("activeProvider", providerId).putString("activeModel", model).apply()
    }

    fun setGithub(token: String, user: String) {
        _githubToken.value = token; _githubUser.value = user
        prefs.edit().putString("githubToken", token).putString("githubUser", user).apply()
    }

    /** the live weather, once the user gave a place for it */
    private val _weatherOn: MutableStateFlow<Boolean>
    private val _bgMode: MutableStateFlow<String>
    init {
        // the sky became the usual look: everyone who had the plain page gets it once, and can go back to it
        if (!prefs.contains("weatherOn")) s("bgMode", "default").let { had ->
            prefs.edit().putBoolean("weatherOn", had == "beautiful").putString("bgMode", if (had == "default") "beautiful" else had).apply()
        }
        _weatherOn = MutableStateFlow(prefs.getBoolean("weatherOn", false)); _bgMode = MutableStateFlow(s("bgMode", "beautiful"))
    }
    val weatherOn = _weatherOn.asStateFlow()
    fun setWeatherOn(v: Boolean) { _weatherOn.value = v; prefs.edit().putBoolean("weatherOn", v).apply() }
    /** the look behind the app: "beautiful" (sky), "default" (plain), "destroyed" (burning city) or "drawn" */
    val bgMode = _bgMode.asStateFlow()
    fun setBgMode(v: String) { _bgMode.value = v; prefs.edit().putString("bgMode", v).apply() }
    /** the last weather read, so the pill shows at once after a restart */
    var weatherSpot: String
        get() = s("weatherSpot"); set(v) { prefs.edit().putString("weatherSpot", v).apply() }
    /** the last real position of the phone (to about 1 km), used when it cannot say where it is right now */
    var weatherSeen: String
        get() = s("weatherSeen"); set(v) { prefs.edit().putString("weatherSeen", v).apply() }
    var weatherCache: String
        get() = s("weatherCache"); set(v) { prefs.edit().putString("weatherCache", v).apply() }
    fun setTheme(v: String) { _theme.value = v; prefs.edit().putString("theme", v).apply() }
    fun setSupabase(url: String, key: String, sync: Boolean) {
        _supaUrl.value = url; _supaKey.value = key; _supaSync.value = sync
        prefs.edit().putString("supaUrl", url).putString("supaKey", key).putBoolean("supaSync", sync).apply()
    }

    /** The context window to show for the model in use: the model's own window when its provider lists it, else the size set in Settings. */
    /** The size used by the meter and by the automatic summarising: your own choice if you made one, else the model's window from its provider, else 128k. */
    fun contextLimit(): Int = if (contextExplicit.value) contextTokens.value else current()?.let { (p, m) -> p.contexts[m] }?.takeIf { it > 0 } ?: contextTokens.value

    /** the built-in model is the one in use (in Auto mode too, while no provider is connected) */
    fun onAura(): Boolean = _providers.value.none { it.id == _activeProvider.value }

    fun current(): Pair<Provider, String>? {
        // nothing chosen (a new install, or the chosen provider was removed): the built-in model, which needs no key
        val p = _providers.value.firstOrNull { it.id == _activeProvider.value } ?: return com.aura.agent.net.AuraOne.pair
        val m = _activeModel.value.ifBlank { p.defaultModel.ifBlank { p.models.firstOrNull().orEmpty() } }
        return if (m.isBlank()) null else p to m
    }
}
