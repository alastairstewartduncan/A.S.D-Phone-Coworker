package com.asd.coworker.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import com.asd.coworker.CoworkerApp
import com.asd.coworker.ai.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.Request
import java.io.File
import java.util.UUID

/** A brand pack: colours, fonts, logo and tone of voice, applied to documents, exports and writing. */
@Serializable
data class BrandPack(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String = "My brand",
    val primary: String = "#0F1B2D",
    val secondary: String = "#4F7BFF",
    val accent: String = "#3DDC97",
    val text: String = "#1F2933",
    val background: String = "#FFFFFF",
    val headingFont: String = "Aptos",
    val bodyFont: String = "Aptos",
    val tagline: String = "",
    /** How the brand sounds, e.g. "Confident, plain English, no jargon". */
    val voice: String = "",
    /** Footer on documents, e.g. "Company Ltd · Confidential". */
    val footer: String = "",
    /** Do's and don'ts, e.g. "Always write the company name in capitals". */
    val rules: String = "",
    /** Logo file name inside the brands folder. */
    val logo: String? = null,
) {
    fun color(hex: String, fallback: Int = Color.BLACK) = runCatching { Color.parseColor(hex.trim()) }.getOrDefault(fallback)
    val primaryInt get() = color(primary)
    val secondaryInt get() = color(secondary)
    val accentInt get() = color(accent)
    val textInt get() = color(text)
    /** Hex without '#', for Word. */
    fun word(hex: String) = hex.trim().removePrefix("#").take(6).uppercase()

    /** For the system prompt: how to write in this brand. */
    fun promptBlock(): String = buildString {
        append("Brand: $name")
        if (tagline.isNotBlank()) append(" — \"$tagline\"")
        append(". When writing documents, emails or posts, follow this brand.")
        if (voice.isNotBlank()) append("\nTone of voice: $voice")
        if (rules.isNotBlank()) append("\nBrand rules: $rules")
        append("\nExports (export_document) are styled with the brand automatically.")
    }
}

/** Saves brand packs in the app's private storage; one can be the default and each project can pick its own. */
object BrandStore {
    private val _brands = MutableStateFlow<List<BrandPack>>(emptyList())
    val brands: StateFlow<List<BrandPack>> = _brands.asStateFlow()
    private var loaded = false

    fun dir(context: Context) = File(context.filesDir, "brands").apply { mkdirs() }
    private fun file(context: Context) = File(dir(context), "brands.json")
    private fun prefs(context: Context) = context.getSharedPreferences("brands", Context.MODE_PRIVATE)

    fun load(context: Context): List<BrandPack> {
        if (!loaded) {
            _brands.value = runCatching { Http.json.decodeFromString<List<BrandPack>>(file(context).readText()) }.getOrDefault(emptyList())
            loaded = true
        }
        return _brands.value
    }

    private fun persist(context: Context, list: List<BrandPack>) {
        _brands.value = list
        file(context).writeText(Http.json.encodeToString(list))
    }

    fun save(context: Context, brand: BrandPack) {
        val list = load(context)
        persist(context, if (list.any { it.id == brand.id }) list.map { if (it.id == brand.id) brand else it } else list + brand)
        if (list.isEmpty()) setDefault(context, brand.id)
    }

    fun delete(context: Context, id: String) {
        load(context).firstOrNull { it.id == id }?.logo?.let { File(dir(context), it).delete() }
        persist(context, load(context).filter { it.id != id })
        if (defaultId(context) == id) prefs(context).edit().remove("default").apply()
    }

    fun defaultId(context: Context): String? = prefs(context).getString("default", null)
    fun setDefault(context: Context, id: String?) = prefs(context).edit().putString("default", id).apply()

    /** "none" means no brand for this project; null means use the default. */
    fun projectChoice(context: Context, projectId: Long): String? = prefs(context).getString("project_$projectId", null)
    fun setProjectChoice(context: Context, projectId: Long, id: String?) =
        prefs(context).edit().apply { if (id == null) remove("project_$projectId") else putString("project_$projectId", id) }.apply()

    /** The brand that applies to a project's outputs, if any. */
    fun forProject(context: Context, projectId: Long): BrandPack? {
        val list = load(context)
        return when (val choice = projectChoice(context, projectId)) {
            "none" -> null
            null -> defaultId(context)?.let { id -> list.firstOrNull { it.id == id } }
            else -> list.firstOrNull { it.id == choice }
        }
    }

    fun logoFile(context: Context, brand: BrandPack?): File? = brand?.logo?.let { File(dir(context), it) }?.takeIf { it.exists() }

    /** Copies a picked image in as the brand's logo (scaled to at most 600 px) and returns its file name. */
    suspend fun importLogo(context: Context, brandId: String, uri: Uri): String = withContext(Dispatchers.IO) {
        val bmp = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) } ?: error("Not an image")
        val scale = minOf(1f, 600f / maxOf(bmp.width, bmp.height))
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val name = "logo-$brandId.png"
        File(dir(context), name).outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
        name
    }

    /** The main colours in a logo (ignoring near-white, near-black and grey), most common first. */
    fun logoColours(file: File, count: Int = 4): List<String> {
        val bmp = BitmapFactory.decodeFile(file.path) ?: return emptyList()
        val small = Bitmap.createScaledBitmap(bmp, 48, 48, true)
        val buckets = HashMap<Int, Int>()
        for (x in 0 until small.width) for (y in 0 until small.height) {
            val c = small.getPixel(x, y)
            if (Color.alpha(c) < 128) continue
            val hsv = FloatArray(3).also { Color.colorToHSV(c, it) }
            if (hsv[1] < 0.18f || hsv[2] < 0.12f || hsv[2] > 0.97f && hsv[1] < 0.1f) continue
            val key = Color.rgb(Color.red(c) / 24 * 24, Color.green(c) / 24 * 24, Color.blue(c) / 24 * 24)
            buckets[key] = (buckets[key] ?: 0) + 1
        }
        return buckets.entries.sortedByDescending { it.value }.map { it.key }
            .fold(mutableListOf<Int>()) { acc, c ->
                if (acc.none { o -> kotlin.math.abs(Color.red(o) - Color.red(c)) + kotlin.math.abs(Color.green(o) - Color.green(c)) + kotlin.math.abs(Color.blue(o) - Color.blue(c)) < 90 }) acc += c
                acc
            }.take(count).map { String.format("#%06X", 0xFFFFFF and it) }
    }

    /** Hints from a website: page title, description, theme colour and the most used colours in its HTML/CSS. */
    suspend fun websiteHints(url: String): String = withContext(Dispatchers.IO) {
        val u = if (url.startsWith("http")) url else "https://$url"
        val html = Http.client.newCall(Request.Builder().url(u).header("User-Agent", "Mozilla/5.0 (Android) ASD-Coworker").build())
            .execute().use { it.body?.string().orEmpty() }.take(600_000)
        val title = Regex("<title[^>]*>(.*?)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim()
        val desc = Regex("""<meta[^>]+name=["']description["'][^>]+content=["']([^"']+)""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
        val theme = Regex("""<meta[^>]+name=["']theme-color["'][^>]+content=["']([^"']+)""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
        val colours = Regex("#[0-9a-fA-F]{6}\\b").findAll(html).map { it.value.uppercase() }
            .filter { it !in setOf("#FFFFFF", "#000000") }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8).map { it.key }
        val fonts = Regex("""font-family\s*:\s*([^;}"]+)""", RegexOption.IGNORE_CASE).findAll(html).map { it.groupValues[1].trim() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3).map { it.key }
        buildString {
            title?.let { append("Website title: $it\n") }
            desc?.let { append("Description: $it\n") }
            theme?.let { append("Theme colour: $it\n") }
            if (colours.isNotEmpty()) append("Most used colours: ${colours.joinToString(", ")}\n")
            if (fonts.isNotEmpty()) append("Fonts: ${fonts.joinToString(" | ")}\n")
            val text = html.replace(Regex("(?s)<(script|style)[^>]*>.*?</\\1>"), " ").replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ").take(1_500)
            append("Sample text: $text")
        }
    }

    /** Pulls the first complete {...} object out of a reply (ignoring code fences and chatter) and reads it leniently. */
    private fun readObject(reply: String): kotlinx.serialization.json.JsonObject? {
        val start = reply.indexOf('{').takeIf { it >= 0 } ?: return null
        var depth = 0; var inString = false; var escape = false
        for (i in start until reply.length) {
            val c = reply[i]
            if (inString) {
                if (escape) escape = false else if (c == '\\') escape = true else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return runCatching { Http.json.parseToJsonElement(reply.substring(start, i + 1)) as kotlinx.serialization.json.JsonObject }.getOrNull() }
            }
        }
        return null
    }

    /** Any JSON value as text: strings as-is, lists joined with "; ", numbers and objects as written. */
    private fun kotlinx.serialization.json.JsonObject.text(vararg keys: String): String? {
        for (k in keys) {
            val v = this[k] ?: this.entries.firstOrNull { it.key.equals(k, true) }?.value ?: continue
            val t = when (v) {
                is kotlinx.serialization.json.JsonPrimitive -> v.content
                is kotlinx.serialization.json.JsonArray -> v.joinToString("; ") { (it as? kotlinx.serialization.json.JsonPrimitive)?.content ?: it.toString() }
                else -> v.toString()
            }.trim()
            if (t.isNotEmpty() && t != "null") return t
        }
        return null
    }

    /** Asks the AI to design (or refine) a brand pack from a description and any hints. */
    suspend fun buildWithAi(app: CoworkerApp, base: BrandPack, description: String, hints: String): BrandPack {
        val system = """
            You are a brand designer. Create a practical brand pack for business documents and apps.
            Reply with ONLY one JSON object (no code fences, no other text) with these string keys:
            "name", "primary", "secondary", "accent", "text", "background" (hex colours like "#1A2B3C"),
            "headingFont", "bodyFont" (fonts available in Microsoft Word, e.g. Aptos, Calibri, Arial, Segoe UI, Georgia, Garamond, Verdana),
            "tagline", "voice" (2–3 sentences on tone of voice), "footer" (short document footer),
            "rules" (3–5 short do/don't rules in ONE string separated by "; ").
            Colours: primary for headings and key elements, secondary for sub-headings, accent sparingly for highlights;
            text must have at least 4.5:1 contrast on background. Respect any colours given in the hints (e.g. from the logo or website).
        """.trimIndent()
        val user = "Current brand (refine it if it has values): ${Http.json.encodeToString(base.copy(logo = null))}\n\nWhat the user wants: $description\n\nHints:\n${hints.ifBlank { "(none)" }}"
        var obj: kotlinx.serialization.json.JsonObject? = null
        var lastError: Throwable? = null
        for (attempt in 0..1) {
            val prompt = if (attempt == 0) user else "$user\n\nYour last reply wasn't valid JSON. Reply with the JSON object only."
            val reply = try {
                app.runner.completeCapable(system, prompt, "brand", null, maxTokens = 1_500)
            } catch (e: Exception) { lastError = e; continue }
            obj = readObject(reply)
            if (obj != null) break
            lastError = IllegalStateException("The AI's reply wasn't a brand pack: ${reply.take(120)}")
        }
        val o = obj ?: throw IllegalStateException(lastError?.message ?: "The AI couldn't design the brand")
        fun hex(v: String?, old: String): String {
            val t = v?.trim()?.let { if (Regex("^[0-9A-Fa-f]{6}$").matches(it)) "#$it" else it } ?: return old
            return if (Regex("^#[0-9A-Fa-f]{6}$").matches(t)) t.uppercase() else old
        }
        return base.copy(
            name = o.text("name") ?: base.name,
            primary = hex(o.text("primary", "primaryColour", "primaryColor"), base.primary),
            secondary = hex(o.text("secondary", "secondaryColour", "secondaryColor"), base.secondary),
            accent = hex(o.text("accent", "accentColour", "accentColor"), base.accent),
            text = hex(o.text("text", "textColour", "textColor"), base.text),
            background = hex(o.text("background", "backgroundColour", "backgroundColor"), base.background),
            headingFont = o.text("headingFont", "heading_font", "headingsFont") ?: base.headingFont,
            bodyFont = o.text("bodyFont", "body_font") ?: base.bodyFont,
            tagline = o.text("tagline") ?: base.tagline,
            voice = o.text("voice", "toneOfVoice", "tone") ?: base.voice,
            footer = o.text("footer") ?: base.footer,
            rules = o.text("rules", "brandRules") ?: base.rules,
        )
    }
}
