package com.asd.coworker.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.asd.coworker.data.decodeMap
import com.asd.coworker.data.encodeMap
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ApiStyle { ANTHROPIC, OPENAI, ON_DEVICE, LITERT }

/** Providers the app can talk to. Anything OpenAI-compatible can be added by base URL. */
enum class ProviderKind(
    val label: String,
    val defaultBaseUrl: String,
    val style: ApiStyle,
    val keyRequired: Boolean,
) {
    ANTHROPIC("Anthropic (Claude)", "https://api.anthropic.com", ApiStyle.ANTHROPIC, true),
    OPENAI("OpenAI", "https://api.openai.com/v1", ApiStyle.OPENAI, true),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", ApiStyle.OPENAI, true),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", ApiStyle.OPENAI, true),
    LOCAL_SERVER("Ollama / LM Studio (home server)", "http://100.64.0.1:11434/v1", ApiStyle.OPENAI, false),
    GEMINI_NANO("On-device (Gemini Nano)", "", ApiStyle.ON_DEVICE, false),
    GEMMA_LOCAL("On-device (Gemma 4)", "", ApiStyle.LITERT, false),
}

/** Each kind of work gets its own provider + model, like the A.S.D apps' AI settings. */
enum class Job(val label: String, val description: String, val defaultProvider: ProviderKind, val defaultModel: String) {
    CHAT("Chat", "Interactive chat in a project", ProviderKind.ANTHROPIC, "claude-sonnet-5-5"),
    SCHEDULED("Scheduled tasks", "Unattended runs on a schedule", ProviderKind.ANTHROPIC, "claude-haiku-5-5"),
}

/** What an agent may do with a tool. */
enum class ToolAccess(val label: String) {
    ALLOW("Allow"),
    ASK("Ask first"),
    OFF("Off");

    companion object {
        /** Tools that change things outside the chat start as "Ask first". */
        private val askByDefault = setOf(
            "create_scheduled_task", "create_workflow", "run_workflow", "create_agent", "create_skill", "attach_to_project",
            "screen_tap", "screen_type", "screen_scroll", "screen_action",
        )

        fun default(tool: String): ToolAccess = if (tool in askByDefault) ASK else ALLOW

        /** MCP tools are named server__tool. */
        fun isMcp(tool: String) = tool.contains("__")

        fun parse(value: String?): ToolAccess? = entries.firstOrNull { it.name == value }
    }
}

data class ProviderSettings(val kind: ProviderKind, val baseUrl: String, val apiKey: String)

data class JobModel(val provider: ProviderKind, val model: String)

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private val crypto = KeyCrypto()

    private fun urlKey(kind: ProviderKind) = stringPreferencesKey("url_${kind.name}")
    private fun apiKeyKey(kind: ProviderKind) = stringPreferencesKey("key_${kind.name}")
    private fun jobProviderKey(job: Job) = stringPreferencesKey("job_${job.name}_provider")
    private fun jobModelKey(job: Job) = stringPreferencesKey("job_${job.name}_model")

    suspend fun provider(kind: ProviderKind): ProviderSettings {
        val prefs = context.dataStore.data.first()
        val url = prefs[urlKey(kind)] ?: kind.defaultBaseUrl
        val key = prefs[apiKeyKey(kind)]?.let { runCatching { crypto.decrypt(it) }.getOrNull() } ?: ""
        return ProviderSettings(kind, url, key)
    }

    suspend fun allProviders(): Map<ProviderKind, ProviderSettings> =
        ProviderKind.entries.associateWith { provider(it) }

    suspend fun saveProvider(settings: ProviderSettings) {
        val encrypted = settings.apiKey.trim().takeIf { it.isNotEmpty() }?.let { crypto.encrypt(it) }
        context.dataStore.edit { prefs ->
            prefs[urlKey(settings.kind)] = settings.baseUrl.trim().trimEnd('/')
            if (encrypted == null) prefs.remove(apiKeyKey(settings.kind)) else prefs[apiKeyKey(settings.kind)] = encrypted
        }
    }

    suspend fun jobModel(job: Job): JobModel {
        val prefs = context.dataStore.data.first()
        val provider = prefs[jobProviderKey(job)]
            ?.let { name -> ProviderKind.entries.firstOrNull { it.name == name } }
            ?: job.defaultProvider
        val model = prefs[jobModelKey(job)] ?: job.defaultModel
        return JobModel(provider, model)
    }

    suspend fun allJobs(): Map<Job, JobModel> = Job.entries.associateWith { jobModel(it) }

    private val toolAccessKey = stringPreferencesKey("tool_access")

    /** App-wide tool access, with defaults filled in for tools not set yet. */
    suspend fun toolAccess(): Map<String, ToolAccess> {
        val stored = decodeMap(context.dataStore.data.first()[toolAccessKey])
        return stored.mapNotNull { (k, v) -> ToolAccess.parse(v)?.let { k to it } }.toMap()
    }

    suspend fun setToolAccess(tool: String, access: ToolAccess) {
        context.dataStore.edit { prefs ->
            val map = decodeMap(prefs[toolAccessKey]).toMutableMap()
            map[tool] = access.name
            prefs[toolAccessKey] = encodeMap(map)
        }
    }

    // ---- Memory shared by every chat and project ----
    private val memoryKey = stringPreferencesKey("memory")
    private val memoryJson = Json { ignoreUnknownKeys = true }
    private val memoryList = ListSerializer(String.serializer())

    suspend fun memory(): List<String> =
        context.dataStore.data.first()[memoryKey]?.let { runCatching { memoryJson.decodeFromString(memoryList, it) }.getOrNull() }
            ?: emptyList()

    suspend fun setMemory(items: List<String>) {
        context.dataStore.edit { it[memoryKey] = memoryJson.encodeToString(memoryList, items) }
    }

    // ---- Prices (£ per million tokens) and monthly budget ----
    private val pricesKey = stringPreferencesKey("prices")
    private val budgetKey = stringPreferencesKey("budget_gbp")
    private val budgetAlertKey = stringPreferencesKey("budget_alert_month")

    /** model id -> (input £/M, output £/M) */
    suspend fun prices(): Map<String, Pair<Double, Double>> =
        decodeMap(context.dataStore.data.first()[pricesKey]).mapNotNull { (model, v) ->
            val parts = v.split(',')
            val i = parts.getOrNull(0)?.toDoubleOrNull()
            val o = parts.getOrNull(1)?.toDoubleOrNull()
            if (i != null && o != null) model to (i to o) else null
        }.toMap()

    suspend fun setPrice(model: String, inPerM: Double?, outPerM: Double?) {
        context.dataStore.edit { prefs ->
            val map = decodeMap(prefs[pricesKey]).toMutableMap()
            if (inPerM == null || outPerM == null) map.remove(model) else map[model] = "$inPerM,$outPerM"
            prefs[pricesKey] = encodeMap(map)
        }
    }

    suspend fun budget(): Double? = context.dataStore.data.first()[budgetKey]?.toDoubleOrNull()

    suspend fun setBudget(value: Double?) {
        context.dataStore.edit { if (value == null) it.remove(budgetKey) else it[budgetKey] = value.toString() }
    }

    suspend fun budgetAlertMonth(): String? = context.dataStore.data.first()[budgetAlertKey]

    suspend fun setBudgetAlertMonth(month: String) {
        context.dataStore.edit { it[budgetAlertKey] = month }
    }

    // ---- Smart model choice ----
    private val routeKey = stringPreferencesKey("auto_route")
    private val fastProviderKey = stringPreferencesKey("fast_provider")
    private val fastModelKey = stringPreferencesKey("fast_model")

    /** The quick/cheap model for simple chat requests, or null when smart choice is off. */
    suspend fun fastModel(): JobModel? {
        val prefs = context.dataStore.data.first()
        if (prefs[routeKey] != "1") return null
        val provider = ProviderKind.entries.firstOrNull { it.name == prefs[fastProviderKey] } ?: return null
        return JobModel(provider, prefs[fastModelKey].orEmpty().ifBlank { return null })
    }

    suspend fun routing(): Pair<Boolean, JobModel> {
        val prefs = context.dataStore.data.first()
        val provider = ProviderKind.entries.firstOrNull { it.name == prefs[fastProviderKey] } ?: ProviderKind.GEMINI_NANO
        return (prefs[routeKey] == "1") to JobModel(provider, prefs[fastModelKey] ?: "gemini-nano")
    }

    suspend fun setRouting(enabled: Boolean, fast: JobModel) {
        context.dataStore.edit {
            it[routeKey] = if (enabled) "1" else "0"
            it[fastProviderKey] = fast.provider.name
            it[fastModelKey] = fast.model.trim()
        }
    }

    // ---- Auto model choice (free first, step up by task) ----
    private val autoKey = stringPreferencesKey("auto_models")
    private val autoMaxKey = stringPreferencesKey("auto_max_tier")
    private fun chatChoiceKey(projectId: Long) = stringPreferencesKey("chat_model_$projectId")

    /** Auto picks the model for each message; on by default. */
    suspend fun autoModels(): Boolean = context.dataStore.data.first()[autoKey] != "0"

    /** The most capable tier Auto may step up to (keeps spend in check). */
    suspend fun autoMaxTier(): com.asd.coworker.ai.Tier =
        com.asd.coworker.ai.Tier.entries.firstOrNull { it.name == context.dataStore.data.first()[autoMaxKey] }
            ?: com.asd.coworker.ai.Tier.BALANCED

    suspend fun setAuto(enabled: Boolean, maxTier: com.asd.coworker.ai.Tier) {
        context.dataStore.edit { it[autoKey] = if (enabled) "1" else "0"; it[autoMaxKey] = maxTier.name }
    }

    /** The model chosen for one chat or project, or null for Auto. */
    suspend fun chatChoice(projectId: Long): JobModel? {
        val raw = context.dataStore.data.first()[chatChoiceKey(projectId)] ?: return null
        val provider = ProviderKind.entries.firstOrNull { it.name == raw.substringBefore('|') } ?: return null
        return JobModel(provider, raw.substringAfter('|'))
    }

    suspend fun setChatChoice(projectId: Long, choice: JobModel?) {
        context.dataStore.edit {
            if (choice == null) it.remove(chatChoiceKey(projectId)) else it[chatChoiceKey(projectId)] = "${choice.provider.name}|${choice.model}"
        }
    }

    // ---- App updates ----
    private val updateTokenKey = stringPreferencesKey("update_token")
    private val updateCheckedKey = stringPreferencesKey("update_checked")

    /** GitHub token that can read the private repo's releases (stored encrypted). */
    suspend fun updateToken(): String =
        context.dataStore.data.first()[updateTokenKey]?.let { runCatching { crypto.decrypt(it) }.getOrNull() }.orEmpty()

    suspend fun setUpdateToken(token: String) {
        val t = token.trim()
        context.dataStore.edit { if (t.isEmpty()) it.remove(updateTokenKey) else it[updateTokenKey] = crypto.encrypt(t) }
    }

    suspend fun lastUpdateCheck(): Long = context.dataStore.data.first()[updateCheckedKey]?.toLongOrNull() ?: 0
    suspend fun setLastUpdateCheck(at: Long) { context.dataStore.edit { it[updateCheckedKey] = at.toString() } }

    // ---- Named settings and keys (web search, proactive assistant…), stored encrypted ----
    private fun secretKey(name: String) = stringPreferencesKey("secret_$name")
    suspend fun secret(name: String): String =
        context.dataStore.data.first()[secretKey(name)]?.let { runCatching { crypto.decrypt(it) }.getOrNull() }.orEmpty()
    suspend fun setSecret(name: String, value: String) {
        val v = value.trim()
        context.dataStore.edit { if (v.isEmpty()) it.remove(secretKey(name)) else it[secretKey(name)] = crypto.encrypt(v) }
    }

    // ---- Daily nudges ----
    private val nudgeKey = stringPreferencesKey("nudges")
    private val nudgeTimeKey = stringPreferencesKey("nudge_time")
    private val lastNudgeKey = stringPreferencesKey("last_nudge")

    suspend fun nudges(): Pair<Boolean, String> {
        val prefs = context.dataStore.data.first()
        return (prefs[nudgeKey] == "1") to (prefs[nudgeTimeKey] ?: "08:15")
    }

    suspend fun setNudges(enabled: Boolean, time: String) {
        context.dataStore.edit { it[nudgeKey] = if (enabled) "1" else "0"; it[nudgeTimeKey] = time.trim() }
    }

    suspend fun lastNudge(): String? = context.dataStore.data.first()[lastNudgeKey]
    suspend fun setLastNudge(text: String) { context.dataStore.edit { it[lastNudgeKey] = text } }

    // ---- Transcription (OpenAI-compatible /audio/transcriptions) ----
    private val transcribeProviderKey = stringPreferencesKey("transcribe_provider")
    private val transcribeModelKey = stringPreferencesKey("transcribe_model")

    suspend fun transcription(): JobModel {
        val prefs = context.dataStore.data.first()
        val provider = ProviderKind.entries.firstOrNull { it.name == prefs[transcribeProviderKey] } ?: ProviderKind.OPENAI
        return JobModel(provider, prefs[transcribeModelKey] ?: "whisper-1")
    }

    suspend fun setTranscription(jobModel: JobModel) {
        context.dataStore.edit {
            it[transcribeProviderKey] = jobModel.provider.name
            it[transcribeModelKey] = jobModel.model.trim()
        }
    }

    suspend fun saveJobModel(job: Job, jobModel: JobModel) {
        context.dataStore.edit { prefs ->
            prefs[jobProviderKey(job)] = jobModel.provider.name
            prefs[jobModelKey(job)] = jobModel.model.trim()
        }
    }
}

/** AES-GCM with a key held in the Android Keystore, so API keys never sit in plain text on disk. */
private class KeyCrypto {
    private val alias = "asd_coworker_api_keys"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun decrypt(encoded: String): String {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }
}
