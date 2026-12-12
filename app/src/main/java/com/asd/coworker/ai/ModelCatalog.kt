package com.asd.coworker.ai

import com.asd.coworker.settings.ProviderKind

/** How capable (and costly) a model is. Auto mode starts at the lowest tier that can do the job. */
enum class Tier(val label: String, val emoji: String) {
    FREE("Free", "🆓"),
    CHEAP("Low cost", "💷"),
    BALANCED("Balanced", "⚖️"),
    BEST("Most capable", "🧠"),
}

/** What a request needs, worked out from the message. */
enum class TaskKind(val label: String, val minTier: Tier) {
    CHAT("Quick chat", Tier.FREE),
    ACTION("Phone action", Tier.CHEAP),
    VISION("Photo or video", Tier.CHEAP),
    WRITING("Writing or summary", Tier.CHEAP),
    DEEP("Analysis, planning or code", Tier.BALANCED),
}

data class CatalogModel(
    val provider: ProviderKind,
    val id: String,
    val name: String,
    val tier: Tier,
    /** US dollars per million tokens (input, output); 0 for free. Approximate list prices, December 2026. */
    val inPerM: Double,
    val outPerM: Double,
    val vision: Boolean,
    /** Reliable at calling tools (phone actions, files, workflows). */
    val goodTools: Boolean,
    val bestFor: String,
    val note: String = "",
) {
    val free get() = inPerM == 0.0 && outPerM == 0.0
    /** e.g. "💷 Low cost · Cloud · sees photos · reliable actions" */
    val typeLabel get() = buildString {
        append("${tier.emoji} ${tier.label} · ")
        append(when (provider) { ProviderKind.GEMINI_NANO, ProviderKind.GEMMA_LOCAL -> "On this phone"; ProviderKind.LOCAL_SERVER -> "Home server"; else -> "Cloud" })
        if (vision) append(" · sees photos")
        if (goodTools) append(" · reliable actions")
    }
    val priceLabel get() = if (free) "Free" else "\$%s in · \$%s out per 1M tokens".format(fmt(inPerM), fmt(outPerM))
    /** Rough cost of a typical chat turn (≈3,000 tokens in, 500 out) in pence. */
    val pencePerTurn get() = (3_000 * inPerM + 500 * outPerM) / 1_000_000 * 79
    private fun fmt(v: Double) = if (v >= 1) "%.0f".format(v) else "%.2f".format(v).trimEnd('0').trimEnd('.')
}

/**
 * Suggested models, cheapest first. Prices change often: these are list prices checked in December 2026,
 * and Settings → Usage → Prices uses your own figures for the cost totals.
 */
object ModelCatalog {
    val models = listOf(
        CatalogModel(ProviderKind.GEMINI_NANO, NanoProvider.MODEL_ID, "Gemini Nano (on this phone)", Tier.FREE, 0.0, 0.0,
            vision = true, goodTools = false,
            bestFor = "Quick questions, rewording and short replies, offline and private",
            note = "Small 4K window; only while the app is open; weak at multi-step actions"),
        CatalogModel(ProviderKind.GEMMA_LOCAL, "gemma-4-e2b", "Gemma 4 E2B (on this phone)", Tier.FREE, 0.0, 0.0,
            vision = true, goodTools = true,
            bestFor = "Offline and private: chat, phone actions, photos and summaries with a 16K window",
            note = "2.6 GB download; fast on the phone's GPU"),
        CatalogModel(ProviderKind.GEMMA_LOCAL, "gemma-4-e4b", "Gemma 4 E4B (on this phone)", Tier.FREE, 0.0, 0.0,
            vision = true, goodTools = true,
            bestFor = "Offline and private, better reasoning: notes, drafting, multi-step phone actions",
            note = "3.7 GB download; a little slower than E2B"),
        CatalogModel(ProviderKind.LOCAL_SERVER, "", "Your home server (Ollama / LM Studio)", Tier.FREE, 0.0, 0.0,
            vision = false, goodTools = true,
            bestFor = "Private, unlimited chat and summaries when you're on your home network or Tailscale",
            note = "Quality depends on the model you run, e.g. qwen3 or llama"),
        CatalogModel(ProviderKind.GEMINI, "gemini-3.1-flash-lite", "Gemini 3.1 Flash-Lite", Tier.FREE, 0.0, 0.0,
            vision = true, goodTools = true,
            bestFor = "Everyday chat, translation and simple tasks at no cost",
            note = "Free tier with daily limits (Google may use free-tier prompts to improve products)"),
        CatalogModel(ProviderKind.GEMINI, "gemini-3.6-flash", "Gemini 3.6 Flash", Tier.FREE, 0.0, 0.0,
            vision = true, goodTools = true,
            bestFor = "Photos, phone actions and longer chats, free within limits",
            note = "Free tier with daily limits; paid tier about \$0.75 / \$3.75"),
        CatalogModel(ProviderKind.OPENAI, "gpt-5-nano", "GPT-5 nano", Tier.CHEAP, 0.05, 0.40,
            vision = true, goodTools = true, bestFor = "Very cheap sorting, extraction and short actions"),
        CatalogModel(ProviderKind.ANTHROPIC, "claude-haiku-5-5", "Claude Haiku 5.5", Tier.CHEAP, 0.10, 0.50,
            vision = true, goodTools = true,
            bestFor = "Phone actions, workflows, meeting summaries and scheduled tasks: fast and reliable with tools"),
        CatalogModel(ProviderKind.OPENAI, "gpt-5.6-luna", "GPT-5.6 Luna", Tier.CHEAP, 0.20, 1.20,
            vision = true, goodTools = true, bestFor = "Everyday work at low cost"),
        CatalogModel(ProviderKind.OPENAI, "gpt-5-mini", "GPT-5 mini", Tier.CHEAP, 0.25, 2.00,
            vision = true, goodTools = true, bestFor = "Summaries and drafting at low cost"),
        CatalogModel(ProviderKind.ANTHROPIC, "claude-sonnet-5-5", "Claude Sonnet 5.5", Tier.BALANCED, 2.0, 10.0,
            vision = true, goodTools = true,
            bestFor = "Reports, plans, documents, code and multi-step agent work: the best all-rounder"),
        CatalogModel(ProviderKind.OPENAI, "gpt-5.6-terra", "GPT-5.6 Terra", Tier.BALANCED, 2.0, 12.0,
            vision = true, goodTools = true, bestFor = "Analysis and writing"),
        CatalogModel(ProviderKind.ANTHROPIC, "claude-opus-5-5", "Claude Opus 5.5", Tier.BEST, 4.0, 20.0,
            vision = true, goodTools = true,
            bestFor = "Hard problems: architecture, long documents, tricky analysis and big agent tasks"),
        CatalogModel(ProviderKind.OPENAI, "gpt-5.5", "GPT-5.5", Tier.BEST, 5.0, 30.0,
            vision = true, goodTools = true, bestFor = "Hard reasoning and long analysis"),
    )

    /**
     * What any model id is and is good for: from the list above, or worked out from its name
     * (for models fetched from a provider). Returns "type" and "use case".
     */
    fun describe(provider: ProviderKind, id: String): Pair<String, String> {
        find(provider, id)?.takeIf { it.id == id || it.id.isEmpty() }?.let { return it.typeLabel to it.bestFor }
        val n = id.lowercase()
        val where = when (provider) { ProviderKind.GEMINI_NANO, ProviderKind.GEMMA_LOCAL -> "On this phone"; ProviderKind.LOCAL_SERVER -> "Home server"; else -> "Cloud" }
        return when {
            listOf("whisper", "transcribe", "speech", "stt").any { it in n } -> "🎙️ Speech-to-text · $where" to "Meeting and voice-note transcription"
            listOf("tts", "audio-preview", "realtime").any { it in n } -> "🔊 Voice · $where" to "Spoken replies and live voice, not chat"
            "embed" in n -> "🔎 Embeddings · $where" to "Project search ranking, not chat"
            listOf("image", "dall-e", "imagen", "veo", "sora").any { it in n } -> "🖼️ Images/video · $where" to "Making pictures or video, not chat"
            "moderation" in n || "guard" in n -> "🛡️ Safety filter · $where" to "Checking content, not chat"
            listOf("opus", "gpt-5.5", "-pro", "o3", "o4", "deep-research", "ultra").any { it in n } ->
                "🧠 Most capable · $where" to "Hard analysis, long documents, big agent tasks"
            listOf("sonnet", "terra", "gpt-5.6", "gpt-5", "gpt-4.1", "gpt-4o", "pro", "large", "70b", "72b").any { it in n } &&
                listOf("mini", "nano", "lite", "flash", "small").none { it in n } ->
                "⚖️ Balanced · $where" to "Reports, plans, code and multi-step work"
            listOf("haiku", "mini", "nano", "lite", "flash", "luna", "small", "8b", "7b", "3b", "1b").any { it in n } ->
                "💷 Low cost · $where" to "Quick chat, phone actions, summaries, scheduled tasks"
            provider == ProviderKind.LOCAL_SERVER || provider == ProviderKind.GEMINI_NANO || provider == ProviderKind.GEMMA_LOCAL -> "🆓 Free · $where" to "Private everyday chat"
            else -> "💬 General · $where" to "General chat and writing"
        }
    }

    /** Suggested models for a provider, for drop-downs. */
    fun forProvider(provider: ProviderKind) = models.filter { it.provider == provider && it.id.isNotEmpty() }

    fun find(provider: ProviderKind, id: String) = models.firstOrNull { it.provider == provider && (it.id == id || it.id.isEmpty()) }

    /** Works out what a message needs. */
    fun classify(text: String?, hasImages: Boolean): TaskKind {
        val t = text?.lowercase()?.trim().orEmpty()
        if (hasImages || listOf("photo", "picture", "image", "video", "camera", "scan").any { it in t }) return TaskKind.VISION
        val deep = listOf("analys", "analyz", "plan ", "strategy", "architect", "code", "debug", "compare", "research", "fit/gap",
            "spreadsheet", "proposal", "business case", "design", "review my", "evaluate", "pros and cons", "step by step")
        if (deep.any { it in t } || t.length > 600) return TaskKind.DEEP
        val action = listOf("record", "start", "stop", "set ", "alarm", "timer", "remind", "call ", "text ", "message", "open ",
            "navigate", "directions", "gps", "route", "walk", "run ", "torch", "volume", "calendar", "schedule", "workflow",
            "send", "play", "turn on", "turn off", "monitor", "listen", "location", "where am i", "save", "create", "add ")
        if (action.any { it in t }) return TaskKind.ACTION
        val writing = listOf("write", "draft", "summar", "email", "letter", "report", "notes", "minutes", "rewrite", "translate", "agenda")
        if (writing.any { it in t } || t.length > 250) return TaskKind.WRITING
        return TaskKind.CHAT
    }
}
