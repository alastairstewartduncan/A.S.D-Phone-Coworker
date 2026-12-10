package com.asd.coworker.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class Project(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Standing instructions added to the system prompt for every run in this project. */
    val instructions: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    /** Agent profile used for this project's chat (null = default assistant). */
    val agentId: Long? = null,
    /** JSON list of skill ids attached to the project. */
    val skillIds: String = "[]",
    /** "project" or "chat" (a standalone chat shown under Chats). */
    val kind: String = KIND_PROJECT,
) {
    companion object {
        const val KIND_PROJECT = "project"
        const val KIND_CHAT = "chat"
        const val NEW_CHAT_NAME = "New chat"
    }
}

/** A reusable agent: persona/instructions, optional model, its skills and tool permissions. */
@Entity(tableName = "agents")
data class AgentProfile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val instructions: String = "",
    /** ProviderKind name; null = use the app's model for the job. */
    val provider: String? = null,
    val model: String? = null,
    /** JSON map tool name -> ALLOW / ASK / OFF. Missing tools inherit the app-wide setting. */
    val toolAccess: String = "{}",
    val skillIds: String = "[]",
    val createdAt: Long = System.currentTimeMillis(),
)

/** A skill: instructions the agent loads only when relevant (like a SKILL.md). */
@Entity(tableName = "skills")
data class Skill(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** When to use it; always visible to the agent. */
    val description: String = "",
    /** Full instructions, loaded on demand. */
    val content: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "messages", indices = [Index("projectId")])
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    /** USER, ASSISTANT or TOOL */
    val role: String,
    val text: String,
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val toolName: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** JSON list of project-relative media paths. */
    val attachments: String? = null,
)

@Entity(tableName = "schedules", indices = [Index("projectId")])
data class Schedule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val name: String,
    val prompt: String,
    val mode: String = MODE_DAILY,
    val intervalMinutes: Int = 60,
    val hour: Int = 7,
    val minute: Int = 0,
    val enabled: Boolean = true,
    val notify: Boolean = true,
    val lastRunAt: Long? = null,
    val lastResult: String? = null,
) {
    companion object {
        const val MODE_DAILY = "DAILY"
        const val MODE_INTERVAL = "INTERVAL"
    }
}

@Entity(tableName = "runs", indices = [Index("scheduleId")])
data class RunLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scheduleId: Long?,
    val projectId: Long,
    val startedAt: Long,
    val finishedAt: Long,
    val ok: Boolean,
    val output: String,
    val model: String,
    val toolCalls: Int,
    val tokensIn: Int,
    val tokensOut: Int,
    val workflowId: Long? = null,
)

/** A saved process: an ordered list of AI and phone-action steps (stored as JSON). */
@Entity(tableName = "workflows", indices = [Index("projectId")])
data class Workflow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val name: String,
    val stepsJson: String = "[]",
    /** Shown as a button on the home-screen widget. */
    val onWidget: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Tokens used by one agent run (a chat turn, scheduled run, workflow step, draft…). */
@Entity(tableName = "token_usage", indices = [Index("projectId")])
data class UsageRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long?,
    /** chat, scheduled, workflow, draft */
    val source: String,
    val provider: String,
    val model: String,
    val tokensIn: Int,
    val tokensOut: Int,
    /** Last chat message of the turn, so the chat can show usage under it. */
    val messageId: Long? = null,
    val at: Long = System.currentTimeMillis(),
)

data class UsageTotal(val tokensIn: Long, val tokensOut: Long, val turns: Int)

data class ModelUsage(val provider: String, val model: String, val tokensIn: Long, val tokensOut: Long, val turns: Int)

data class ModelSourceUsage(
    val provider: String,
    val model: String,
    val source: String,
    val tokensIn: Long,
    val tokensOut: Long,
    val turns: Int,
)

data class ProjectUsage(val projectId: Long?, val tokensIn: Long, val tokensOut: Long, val turns: Int)

/** A remote MCP server (Streamable HTTP). */
@Entity(tableName = "mcp_servers")
data class McpServer(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    /** "Bearer xyz" style value for the Authorization header, or "Header-Name: value". */
    val auth: String = "",
    val enabled: Boolean = true,
    /** Ask before each tool call from this server unless tool access says otherwise. */
    val askFirst: Boolean = true,
)

/** Something that starts a workflow: a place, charging, Wi-Fi, a notification or a link/NFC tag. */
@Entity(tableName = "triggers", indices = [Index("workflowId")])
data class Trigger(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workflowId: Long,
    /** ARRIVE, LEAVE, CHARGING, WIFI, NOTIFICATION, LINK */
    val type: String,
    /** JSON map of settings: lat, lng, radius, label, app, contains, cooldown */
    val config: String = "{}",
    /** true: run in the background; false: show a notification to tap. */
    val autoRun: Boolean = false,
    val enabled: Boolean = true,
    val lastFired: Long? = null,
)

/** A project task: from chat, a meeting or added by hand. */
@Entity(tableName = "tasks", indices = [Index("projectId")])
data class TaskItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val title: String,
    val details: String = "",
    val owner: String = "",
    /** yyyy-MM-dd or blank */
    val due: String = "",
    /** OPEN or DONE */
    val status: String = STATUS_OPEN,
    /** Where it came from, e.g. "meeting 2026-12-10" or "chat". */
    val source: String = "",
    val createdAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val STATUS_OPEN = "OPEN"
        const val STATUS_DONE = "DONE"
    }
}
