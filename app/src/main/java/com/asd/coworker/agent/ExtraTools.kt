package com.asd.coworker.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.asd.coworker.CoworkerApp
import com.asd.coworker.R
import com.asd.coworker.ai.McpClient
import com.asd.coworker.ai.ToolSpec
import com.asd.coworker.data.McpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.time.ZoneId

/** An MCP tool plus the server it came from (for access defaults). */
class McpTool(val server: McpServer, val tool: AgentTool)

private fun safeName(server: String, tool: String): String {
    val clean = { s: String -> s.replace(Regex("[^A-Za-z0-9_-]"), "_") }
    return (clean(server).take(20) + "__" + clean(tool)).take(64)
}

/** Connects to every enabled MCP server (in parallel, with a time limit) and wraps their tools. */
suspend fun mcpTools(app: CoworkerApp): List<McpTool> = coroutineScope {
    app.db.mcp().enabled().map { server ->
        async {
            withTimeoutOrNull(10_000) {
                runCatching {
                    val client = McpClient(server)
                    client.connect()
                    client.listTools().map { def ->
                        val schema = if (def.inputSchema["type"] == null) {
                            JsonObject(def.inputSchema + ("type" to kotlinx.serialization.json.JsonPrimitive("object")))
                        } else def.inputSchema
                        McpTool(
                            server,
                            AgentTool(
                                ToolSpec(
                                    safeName(server.name, def.name),
                                    "[${server.name}] ${def.description}".take(1000),
                                    schema,
                                )
                            ) { args -> client.callTool(def.name, args) },
                        )
                    }
                }.onFailure { Log.w("Mcp", "Couldn't load ${server.name}: ${it.message}") }.getOrNull()
            }.orEmpty()
        }
    }.flatMap { it.await() }
}

/** Tests a server: returns its tool names or throws. */
suspend fun testMcpServer(server: McpServer): List<String> {
    val client = McpClient(server)
    client.connect()
    return client.listTools().map { it.name }
}

/** Long-term memory shared by every chat, project and agent. */
fun memoryTools(app: CoworkerApp): List<AgentTool> = listOf(
    tool(
        "remember",
        "Save a lasting fact about the user or their preferences to memory, used in every chat and project.",
        schema("fact" to "One short fact, e.g. 'Prefers British English'", required = listOf("fact")),
    ) { args ->
        val fact = args.arg("fact").trim()
        val items = app.settings.memory()
        if (items.any { it.equals(fact, ignoreCase = true) }) "Already remembered."
        else {
            app.settings.setMemory(items + fact)
            "Remembered: $fact"
        }
    },
    tool(
        "forget",
        "Remove saved memory items that contain the given text.",
        schema("text" to "Text to match", required = listOf("text")),
    ) { args ->
        val text = args.arg("text")
        val items = app.settings.memory()
        val kept = items.filterNot { it.contains(text, ignoreCase = true) }
        app.settings.setMemory(kept)
        "Forgot ${items.size - kept.size} item(s)."
    },
)

/** Cost in £ for a token count using the user's per-model prices, or null if no price is set. */
fun costGbp(prices: Map<String, Pair<Double, Double>>, model: String, tokensIn: Long, tokensOut: Long): Double? =
    prices[model]?.let { (pin, pout) -> tokensIn / 1_000_000.0 * pin + tokensOut / 1_000_000.0 * pout }

fun monthStartMillis(): Long =
    LocalDate.now().withDayOfMonth(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Notifies once a month when spending passes the budget. */
suspend fun checkBudget(app: CoworkerApp) {
    val budget = app.settings.budget() ?: return
    val prices = app.settings.prices()
    if (prices.isEmpty()) return
    val month = LocalDate.now().toString().take(7)
    if (app.settings.budgetAlertMonth() == month) return
    val spent = app.db.usage().byModelSince(monthStartMillis()).sumOf { costGbp(prices, it.model, it.tokensIn, it.tokensOut) ?: 0.0 }
    if (spent < budget) return
    app.settings.setBudgetAlertMonth(month)
    notifyBudget(app, spent, budget)
}

private fun notifyBudget(context: Context, spent: Double, budget: Double) {
    val nm = context.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("budget", "Budget alerts", NotificationManager.IMPORTANCE_DEFAULT))
    val n = NotificationCompat.Builder(context, "budget")
        .setSmallIcon(R.drawable.ic_stat_agent)
        .setContentTitle("AI budget reached")
        .setContentText("£%.2f spent this month (budget £%.2f)".format(spent, budget))
        .setAutoCancel(true)
        .build()
    runCatching { NotificationManagerCompat.from(context).notify(9001, n) }
}

@Suppress("unused")
private fun emptySchema() = buildJsonObject {
    put("type", "object")
    putJsonObject("properties") { }
}
