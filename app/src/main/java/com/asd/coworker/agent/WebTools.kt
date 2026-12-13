package com.asd.coworker.agent

import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.Http
import com.asd.coworker.settings.ProviderKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

object WebKeys {
    const val BRAVE = "brave_search"
    const val TAVILY = "tavily"
}

data class WebResult(val title: String, val url: String, val snippet: String)

/** Web search: Brave or Tavily with your key, otherwise Google Search through Gemini (uses your Gemini key), with DuckDuckGo (no key) as the fallback. */
object WebSearch {
    private fun str(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull

    /**
     * Searches with your keyed service, and if that fails (out of quota, no key, network error) falls back to
     * DuckDuckGo, which needs no key, so a search still comes back.
     */
    suspend fun search(app: CoworkerApp, query: String, count: Int = 8): Pair<List<WebResult>, String?> = withContext(Dispatchers.IO) {
        try {
            val found = keyed(app, query, count)
            if (found.first.isEmpty() && found.second.isNullOrBlank()) duckDuckGo(query, count) else found
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val backup = runCatching { duckDuckGo(query, count) }.getOrNull()
            if (backup == null || backup.first.isEmpty()) throw java.io.IOException(friendly(e))
            backup.first to "(Searched with DuckDuckGo because ${friendly(e)})"
        }
    }

    /** A short reason for the failure, not the whole JSON error. */
    private fun friendly(e: Exception): String {
        val m = e.message.orEmpty()
        return when {
            "HTTP 429" in m && "Gemini" in m -> "the Gemini key's daily Google Search allowance is used up"
            "HTTP 429" in m -> "the search service's quota is used up"
            "needs a key" in m -> "no search key is set"
            else -> m.substringBefore(": {").take(120)
        }
    }

    /** DuckDuckGo's plain HTML results page: no key, no account. */
    private fun duckDuckGo(query: String, count: Int): Pair<List<WebResult>, String?> {
        val body = "q=${URLEncoder.encode(query, "UTF-8")}&kl=uk-en".toRequestBody("application/x-www-form-urlencoded".toMediaType())
        val req = Request.Builder().url("https://html.duckduckgo.com/html/")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 17; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
            .post(body).build()
        val html = Http.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("DuckDuckGo HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        fun clean(t: String) = android.text.Html.fromHtml(t, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
        val links = Regex("""<a[^>]+class="result__a"[^>]+href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL).findAll(html).toList()
        val snippets = Regex("""class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL).findAll(html).map { clean(it.groupValues[1]) }.toList()
        val results = links.mapIndexedNotNull { i, m ->
            var url = clean(m.groupValues[1])
            // Result links go through DuckDuckGo's redirect: the real address is in "uddg".
            Regex("""[?&]uddg=([^&]+)""").find(url)?.let { url = java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }
            if (url.startsWith("//")) url = "https:$url"
            if (!url.startsWith("http") || "duckduckgo.com/y.js" in url) null
            else WebResult(clean(m.groupValues[2]), url, snippets.getOrNull(i).orEmpty())
        }.take(count)
        return results to null
    }

    private suspend fun keyed(app: CoworkerApp, query: String, count: Int): Pair<List<WebResult>, String?> {
        val brave = app.settings.secret(WebKeys.BRAVE)
        val tavily = app.settings.secret(WebKeys.TAVILY)
        return when {
            brave.isNotBlank() -> {
                val req = Request.Builder()
                    .url("https://api.search.brave.com/res/v1/web/search?count=$count&country=gb&q=" + URLEncoder.encode(query, "UTF-8"))
                    .header("Accept", "application/json").header("X-Subscription-Token", brave).build()
                val root = Http.client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw java.io.IOException("Brave search HTTP ${r.code}")
                    Http.json.parseToJsonElement(r.body!!.string()) as JsonObject
                }
                val results = ((root["web"] as? JsonObject)?.get("results") as? JsonArray).orEmpty().mapNotNull { e ->
                    val o = e as? JsonObject ?: return@mapNotNull null
                    WebResult(str(o, "title").orEmpty(), str(o, "url") ?: return@mapNotNull null,
                        (str(o, "description").orEmpty() + (str(o, "age")?.let { " ($it)" } ?: "")).replace(Regex("<[^>]+>"), ""))
                }
                results to null
            }
            tavily.isNotBlank() -> {
                val body = buildJsonObject {
                    put("api_key", tavily); put("query", query); put("max_results", count)
                    put("search_depth", "basic"); put("include_answer", true)
                }.toString().toRequestBody("application/json".toMediaType())
                val req = Request.Builder().url("https://api.tavily.com/search").header("Authorization", "Bearer $tavily").post(body).build()
                val root = Http.client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw java.io.IOException("Tavily search HTTP ${r.code}")
                    Http.json.parseToJsonElement(r.body!!.string()) as JsonObject
                }
                val results = (root["results"] as? JsonArray).orEmpty().mapNotNull { e ->
                    val o = e as? JsonObject ?: return@mapNotNull null
                    WebResult(str(o, "title").orEmpty(), str(o, "url") ?: return@mapNotNull null, str(o, "content").orEmpty().take(400))
                }
                results to str(root, "answer")
            }
            else -> gemini(app, query)
        }
    }

    /** Google Search grounding through Gemini: returns its answer and the web sources it used. */
    private fun gemini(app: CoworkerApp, query: String): Pair<List<WebResult>, String?> {
        val key = kotlinx.coroutines.runBlocking { app.settings.provider(ProviderKind.GEMINI) }.apiKey
        if (key.isBlank()) throw java.io.IOException(
            "Web search needs a key: add a free Brave Search or Tavily key in Settings → Web search, or a Gemini key (uses Google Search)."
        )
        val body = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray { add(buildJsonObject { put("text", "Search the web and answer factually with dates: $query") }) })
                })
            })
            put("tools", buildJsonArray { add(buildJsonObject { put("google_search", buildJsonObject { }) }) })
        }.toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.6-flash:generateContent")
            .header("x-goog-api-key", key).post(body).build()
        val root = Http.client.newCall(req).execute().use { r ->
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw java.io.IOException("Gemini search HTTP ${r.code}: ${t.take(150)}")
            Http.json.parseToJsonElement(t) as JsonObject
        }
        val cand = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
        val answer = ((cand?.get("content") as? JsonObject)?.get("parts") as? JsonArray)
            ?.joinToString(" ") { str(it as? JsonObject, "text").orEmpty() }?.trim()
        val chunks = ((cand?.get("groundingMetadata") as? JsonObject)?.get("groundingChunks") as? JsonArray).orEmpty()
        val results = chunks.mapNotNull { c ->
            val web = (c as? JsonObject)?.get("web") as? JsonObject ?: return@mapNotNull null
            WebResult(str(web, "title").orEmpty(), str(web, "uri") ?: return@mapNotNull null, "")
        }
        return results to answer
    }

    /** Fetches a page and returns readable text. */
    suspend fun pageText(url: String, max: Int = 6_000): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 15) ASD-Coworker").build()
        Http.client.newCall(req).execute().use { r ->
            val html = r.body?.string().orEmpty().take(800_000)
            html.replace(Regex("(?is)<(script|style|nav|footer|header|noscript|svg)[^>]*>.*?</\\1>"), " ")
                .replace(Regex("(?i)<br\\s*/?>|</p>|</h\\d>|</li>"), "\n")
                .replace(Regex("<[^>]+>"), " ")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                .replace(Regex("[ \\t]+"), " ").replace(Regex("\\n\\s*\\n+"), "\n").trim().take(max)
        }
    }
}

fun webTools(app: CoworkerApp, projectId: Long): List<AgentTool> = listOf(
    tool(
        "web_search",
        "Search the web for current information (news, prices, products, people, docs). Returns titles, links and snippets to cite.",
        schema("query" to "Search query, short and specific", required = listOf("query")),
    ) { args ->
        val (results, answer) = WebSearch.search(app, args.arg("query"))
        if (results.isEmpty() && answer.isNullOrBlank()) return@tool "No results."
        buildString {
            answer?.takeIf { it.isNotBlank() }?.let { append("Summary: ${it.take(1_500)}\n\n") }
            results.forEachIndexed { i, r -> append("[${i + 1}] ${r.title}\n${r.url}\n${r.snippet}\n\n") }
            append("Cite sources as [n] with their links. Use http_get or research to read a page in full.")
        }
    },
    tool(
        "research",
        "Deep research: searches several angles, reads the best pages, and returns the material with numbered sources so you can " +
            "write a well-cited answer or report. Use for questions that need more than one search.",
        schema(
            "question" to "The research question",
            "angles" to "Optional extra search queries, one per line (other angles, comparisons, recent news)",
            required = listOf("question"),
        ),
    ) { args ->
        val question = args.arg("question")
        val queries = (listOf(question) + args.optArg("angles").orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }).take(4)
        val found = LinkedHashMap<String, WebResult>()
        val answers = mutableListOf<String>()
        for (q in queries) {
            runCatching { WebSearch.search(app, q, 6) }.getOrNull()?.let { (rs, a) ->
                rs.forEach { r -> found.putIfAbsent(r.url.substringBefore('#'), r) }
                a?.takeIf { it.isNotBlank() }?.let { answers += it.take(800) }
            }
        }
        if (found.isEmpty() && answers.isEmpty()) return@tool "Nothing found for that question."
        val top = found.values.take(6)
        val pages = coroutineScope {
            top.map { r -> async { withTimeoutOrNull(12_000) { runCatching { WebSearch.pageText(r.url, 4_500) }.getOrNull() } } }.awaitAll()
        }
        buildString {
            append("Research material for: $question\n\n")
            if (answers.isNotEmpty()) append("Search summaries:\n${answers.joinToString("\n")}\n\n")
            top.forEachIndexed { i, r ->
                append("[${i + 1}] ${r.title} — ${r.url}\n")
                append((pages[i]?.takeIf { it.length > 200 } ?: r.snippet).trim()).append("\n\n")
            }
            append("Write the answer from this material only, cite every claim as [n] with a Sources list of links, ")
            append("say where sources disagree or are out of date, and offer to save it as a report (write_file) and export it.")
        }
    },
)
