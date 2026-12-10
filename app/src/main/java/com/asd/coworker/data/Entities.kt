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
