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
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ApiStyle { ANTHROPIC, OPENAI, ON_DEVICE }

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
        )

        fun default(tool: String): ToolAccess = if (tool in askByDefault) ASK else ALLOW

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
