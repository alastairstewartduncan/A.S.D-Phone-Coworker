package com.asd.coworker.agent

import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.CatalogModel
import com.asd.coworker.ai.LlmProvider
import com.asd.coworker.ai.LlmRequest
import com.asd.coworker.ai.LlmResponse
import com.asd.coworker.ai.ModelCatalog
import com.asd.coworker.ai.NanoProvider
import com.asd.coworker.ai.Providers
import com.asd.coworker.ai.TaskKind
import com.asd.coworker.ai.Tier
import com.asd.coworker.settings.ApiStyle
import com.asd.coworker.settings.Job
import com.asd.coworker.settings.JobModel
import com.asd.coworker.settings.ProviderKind
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException

/** What Auto picked for a chat, shown under the chat's title. */
data class RouteInfo(val model: JobModel, val name: String, val task: TaskKind, val reason: String)

/** The latest Auto choice per chat or project. */
object ModelRoutes {
    val last = MutableStateFlow<Map<Long, RouteInfo>>(emptyMap())
    fun set(projectId: Long, info: RouteInfo) = last.update { it + (projectId to info) }
}

/**
 * Tries each model in turn: if the free one fails (quota used up, no signal, Nano's window too small),
 * the next one takes over. Remembers which model answered so usage is recorded against it.
 */
class ChainProvider(private val chain: List<Pair<JobModel, LlmProvider>>, private val onSwitch: (JobModel, String) -> Unit = { _, _ -> }) : LlmProvider {
    @Volatile var used: JobModel = chain.first().first
        private set
    private var start = 0

    override suspend fun complete(request: LlmRequest): LlmResponse {
        var lastError: Exception? = null
        for (i in start until chain.size) {
            val (model, provider) = chain[i]
            try {
                val response = provider.complete(request.copy(model = model.model))
                used = model
                start = i // stay on the model that worked for the rest of this turn
                return response
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                chain.getOrNull(i + 1)?.let { onSwitch(it.first, e.message ?: "error") }
            }
        }
        throw lastError ?: IOException("No model could answer")
    }

    override suspend fun listModels(): List<String> = emptyList()
}

class AutoRouter(private val app: CoworkerApp) {
    private var nanoCheckedAt = 0L
    private var nanoReady = false

    private suspend fun nanoAvailable(): Boolean {
        val now = System.currentTimeMillis()
        if (now - nanoCheckedAt > 10 * 60_000) {
            nanoReady = runCatching { Generation.getClient().checkStatus() == FeatureStatus.AVAILABLE }.getOrDefault(false)
            nanoCheckedAt = now
        }
        return nanoReady
    }

    /** Models you can use right now: keys added, home server set up, Nano downloaded. */
    suspend fun available(): List<CatalogModel> {
        val providers = app.settings.allProviders()
        val chat = app.settings.jobModel(Job.CHAT)
        val fast = app.settings.routing().second
        val homeModel = listOf(chat, fast).firstOrNull { it.provider == ProviderKind.LOCAL_SERVER && it.model.isNotBlank() }?.model
        val list = ModelCatalog.models.mapNotNull { m ->
            when {
                m.provider == ProviderKind.GEMINI_NANO -> m.takeIf { nanoAvailable() }
                m.provider == ProviderKind.GEMMA_LOCAL -> m.takeIf { com.asd.coworker.ai.GemmaModels.file(app, m.id) != null }
                m.provider == ProviderKind.LOCAL_SERVER -> homeModel?.let { m.copy(id = it, name = "Home server · $it") }
                providers[m.provider]?.apiKey.isNullOrBlank() -> null
                else -> m
            }
        }.toMutableList()
        // The model set in Settings → Chat counts too, even if it isn't in the suggested list.
        if (chat.provider.style != ApiStyle.ON_DEVICE && list.none { it.provider == chat.provider && it.id == chat.model } &&
            (!chat.provider.keyRequired || !providers[chat.provider]?.apiKey.isNullOrBlank()) && chat.provider != ProviderKind.LOCAL_SERVER
        ) {
            list += CatalogModel(chat.provider, chat.model, chat.model, Tier.BALANCED, 0.0, 0.0, true, true, "Your chosen chat model")
        }
        return list
    }

    /** The models to try for this task, best fit first (cheapest that can do it, then stepping up). */
    suspend fun rank(task: TaskKind, online: Boolean): List<CatalogModel> {
        val maxTier = app.settings.autoMaxTier()
        val all = available().filter { online || it.provider == ProviderKind.GEMINI_NANO || it.provider == ProviderKind.GEMMA_LOCAL || it.provider == ProviderKind.LOCAL_SERVER }
        val fits = all.filter { m ->
            when (task) {
                TaskKind.CHAT -> true
                TaskKind.ACTION -> m.goodTools
                TaskKind.VISION -> m.vision
                TaskKind.WRITING -> m.provider != ProviderKind.GEMINI_NANO
                TaskKind.DEEP -> m.provider != ProviderKind.GEMINI_NANO
            } && m.tier <= maxTier
        }
        val order = compareBy<CatalogModel>({ if (it.tier >= task.minTier) 0 else 1 }, { it.tier.ordinal }, { it.pencePerTurn }, { ModelCatalog.models.indexOfFirst { c -> c.id == it.id } })
        val ranked = fits.sortedWith(order)
        // If nothing suits, fall back to anything that works (Nano when offline).
        return ranked.ifEmpty { all.sortedBy { it.tier.ordinal } }
    }

    fun reason(task: TaskKind, m: CatalogModel): String = when {
        m.free -> "${task.label}: free model is enough"
        task == TaskKind.DEEP -> "${task.label}: needs a stronger model"
        else -> "${task.label}: cheapest model that does this well"
    }

    /** Builds the provider chain for the ranked models (up to three). */
    suspend fun chain(models: List<CatalogModel>, onSwitch: (JobModel, String) -> Unit): ChainProvider {
        val picked = models.take(3)
        val entries = picked.mapIndexed { i, m ->
            val jm = JobModel(m.provider, m.id)
            val provider: LlmProvider = if (m.provider == ProviderKind.GEMINI_NANO) NanoProvider(strict = i < picked.size - 1)
                else if (m.provider == ProviderKind.GEMMA_LOCAL) com.asd.coworker.ai.GemmaProvider(strict = i < picked.size - 1)
                else Providers.create(app.settings.provider(m.provider))
            jm to provider
        }
        return ChainProvider(entries, onSwitch)
    }
}
