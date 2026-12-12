package com.aura.agent.agent

import com.aura.agent.App
import com.aura.agent.data.Provider
import com.aura.agent.data.VaultKey
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Every key the user gave the app (GitHub, Vercel, the hidden API keys, AI provider keys) goes to the user's own sandbox as
 * environment variables, so its commands can use them: git push, gh, vercel, curl with $OPENWEATHER_API_KEY and so on.
 * The model only learns the variable names; the values travel in the request body (never in a command line or a file),
 * stay in that task's memory, and are hidden from every output.
 */
object SandboxKeys {
    data class Key(val env: String, val value: String, val about: String, val source: String = "")

    /** well-known services and the variable their tools read */
    private val KNOWN = mapOf(
        "github" to "GITHUB_TOKEN", "gh" to "GITHUB_TOKEN", "vercel" to "VERCEL_TOKEN", "npm" to "NPM_TOKEN", "netlify" to "NETLIFY_AUTH_TOKEN",
        "huggingface" to "HF_TOKEN", "hf" to "HF_TOKEN", "cloudflare" to "CLOUDFLARE_API_TOKEN", "supabase" to "SUPABASE_ACCESS_TOKEN",
        "openai" to "OPENAI_API_KEY", "anthropic" to "ANTHROPIC_API_KEY", "claude" to "ANTHROPIC_API_KEY", "gemini" to "GEMINI_API_KEY",
        "google" to "GOOGLE_API_KEY", "groq" to "GROQ_API_KEY", "openrouter" to "OPENROUTER_API_KEY", "mistral" to "MISTRAL_API_KEY",
        "deepseek" to "DEEPSEEK_API_KEY", "together" to "TOGETHER_API_KEY", "xai" to "XAI_API_KEY", "grok" to "XAI_API_KEY",
        "cohere" to "COHERE_API_KEY", "perplexity" to "PERPLEXITY_API_KEY", "replicate" to "REPLICATE_API_TOKEN", "stripe" to "STRIPE_SECRET_KEY",
        "railway" to "RAILWAY_TOKEN", "render" to "RENDER_API_KEY", "fly" to "FLY_API_TOKEN", "telegram" to "TELEGRAM_BOT_TOKEN",
        "discord" to "DISCORD_TOKEN", "elevenlabs" to "ELEVENLABS_API_KEY", "cerebras" to "CEREBRAS_API_KEY", "nvidia" to "NVIDIA_API_KEY",
        "fireworks" to "FIREWORKS_API_KEY", "firebase" to "FIREBASE_TOKEN", "expo" to "EXPO_TOKEN", "docker" to "DOCKER_TOKEN",
    )

    /** AI providers by address: the variable their SDKs read */
    private val HOSTS = listOf(
        "openai.com" to "OPENAI_API_KEY", "anthropic.com" to "ANTHROPIC_API_KEY", "generativelanguage.googleapis.com" to "GEMINI_API_KEY",
        "groq.com" to "GROQ_API_KEY", "openrouter.ai" to "OPENROUTER_API_KEY", "mistral.ai" to "MISTRAL_API_KEY", "deepseek.com" to "DEEPSEEK_API_KEY",
        "together.xyz" to "TOGETHER_API_KEY", "together.ai" to "TOGETHER_API_KEY", "x.ai" to "XAI_API_KEY", "cerebras.ai" to "CEREBRAS_API_KEY",
        "nvidia.com" to "NVIDIA_API_KEY", "fireworks.ai" to "FIREWORKS_API_KEY", "perplexity.ai" to "PERPLEXITY_API_KEY", "cohere" to "COHERE_API_KEY",
    )

    private val ENDS = Regex("(KEY|TOKEN|SECRET|PASSWORD|PASS|PAT|URL|URI|DSN|ID|USER|USERNAME|HOST|PORT)$")
    private val VALID = Regex("^[A-Z_][A-Z0-9_]{0,127}$")

    /** "openweather" -> OPENWEATHER_API_KEY, "database_url" -> DATABASE_URL, "vercel" -> VERCEL_TOKEN */
    fun envName(raw: String): String {
        val low = raw.trim().lowercase()
        KNOWN[low]?.let { return it }
        KNOWN[low.removeSuffix("-key").removeSuffix("_key").removeSuffix("-token").removeSuffix("_token")]?.let { return it }
        var up = raw.trim().uppercase().replace(Regex("[^A-Z0-9]+"), "_").trim('_')
        if (up.isEmpty()) return ""
        if (up[0].isDigit()) up = "KEY_$up"
        return (if (ENDS.containsMatchIn(up)) up else up + "_API_KEY").take(128)
    }

    private fun providerEnv(p: Provider): String {
        val host = runCatching { java.net.URI(p.baseUrl.trim()).host.orEmpty().lowercase() }.getOrDefault("")
        HOSTS.firstOrNull { (h, _) -> host == h || host.endsWith(".$h") || (h == "cohere" && "cohere" in host) }?.let { return it.second }
        return envName(p.name)
    }

    private fun styleNote(k: VaultKey) = when (k.style) {
        "header" -> "send it in the ${k.param.ifBlank { "X-API-Key" }} header"
        "basic" -> "user:password for basic auth"
        "query" -> "send it as ?${k.param.ifBlank { "key" }}="
        else -> "send it as Authorization: Bearer"
    }

    /** Everything the app holds, one variable per key; the first source of a name wins (the GitHub connection, then the key box...). */
    fun build(github: String, githubUser: String, codespacePat: String, vercel: String, vault: List<VaultKey>, providers: List<Provider>, voiceKey: String,
              own: List<com.aura.agent.data.EnvVar> = emptyList()): List<Key> {
        val out = LinkedHashMap<String, Key>()
        var source = ""
        fun add(env: String, value: String, about: String) {
            val v = value.trim()
            if (v.isEmpty() || !VALID.matches(env) || env in out) return
            out[env] = Key(env, v, about, source)
        }
        source = "Your variable"
        for (e in own) add(e.name, e.value, "a variable the user set for the sandbox")
        source = "GitHub"
        val gh = github.ifBlank { codespacePat }
        if (gh.isNotBlank()) {
            val who = if (github.isNotBlank() && githubUser.isNotBlank()) " (signed in as $githubUser)" else ""
            add("GITHUB_TOKEN", gh, "GitHub$who: git push, gh and the GitHub API work as the user")
            add("GH_TOKEN", gh, "the same GitHub token, for the gh command")
        }
        source = "API key box"
        for (k in vault) {
            if (k.key.isBlank()) continue
            val where = if (k.baseUrl.isBlank()) "" else " for ${k.baseUrl.trimEnd('/')}"
            add(envName(k.name), k.key, "the user's '${k.name}' key$where (${styleNote(k)})")
        }
        source = "Vercel"
        if (vercel.isNotBlank()) add("VERCEL_TOKEN", vercel, "Vercel (the vercel command reads it; or call the Vercel API with it)")
        source = "AI provider"
        for (p in providers) if (p.apiKey.isNotBlank()) add(providerEnv(p), p.apiKey, "${p.name} AI API key (${p.baseUrl.trimEnd('/')})")
        source = "Voice"
        if (voiceKey.isNotBlank()) add("GEMINI_API_KEY", voiceKey, "Google Gemini API key")
        return out.values.toList()
    }

    /** What this user's sandbox gets now: only their own variables when they switched the app's keys off in Settings. */
    fun of(app: App): List<Key> {
        // the user's own variables always go: they were set for the sandbox on purpose
        if (!app.extras.sandboxKeys.value) return build("", "", "", "", emptyList(), emptyList(), "", app.extras.envVars.value)
        val s = app.store
        return build(s.githubToken.value, s.githubUser.value, s.codespacePat.value, s.vercelToken.value, app.extras.vault.value, s.providers.value, s.voiceKeyOwn.value,
            app.extras.envVars.value)
    }

    fun env(keys: List<Key>): Map<String, String> = keys.associate { it.env to it.value }

    /** names and what each is for, never a value */
    fun info(keys: List<Key>): JsonArray = buildJsonArray { keys.forEach { k -> add(buildJsonObject { put("name", k.env); put("about", k.about) }) } }

    /** Every spelling of a key that could show up in an output. */
    private fun variants(keys: List<Key>): List<String> =
        keys.flatMap { k -> listOf(k.value, java.net.URLEncoder.encode(k.value, "UTF-8")) + (if (":" in k.value) k.value.split(":", limit = 2) else emptyList()) }
            .filter { it.length >= 8 }.distinct().sortedByDescending { it.length }

    fun redact(text: String, keys: List<Key>): String = if (keys.isEmpty()) text else variants(keys).fold(text) { acc, v -> acc.replace(v, "[hidden]") }

    /** For the model: which variables hold the user's keys on the sandbox (names only). */
    fun promptNote(keys: List<Key>): String = if (keys.isEmpty()) "" else
        "Keys and tokens you can use on the user's sandbox. They are already set as environment variables in every sandbox command; their values are hidden from you " +
            "and from every output. Write \$NAME in a command (for example curl -H \"Authorization: Bearer \$OPENAI_API_KEY\"), never the value; never print them, write them " +
            "into a file or commit them. When the work needs one of these services, use the key; do not ask the user for a key listed here.\n" +
            keys.joinToString("\n") { "- \$${it.env}: ${it.about}" }
}
