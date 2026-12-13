package com.asd.coworker.ai

import com.asd.coworker.data.MessageEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

enum class Role { USER, ASSISTANT, TOOL }

@Serializable
data class ToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
    /** Provider data that must be sent back with the call: Gemini 3's thought signature ("extra_content" JSON). */
    val extra: String? = null,
)

/** Provider-neutral message. Each provider adapter converts to its own wire format. */
data class ChatMsg(
    val role: Role,
    val text: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    /** Project-relative paths of photos/videos attached to this message. */
    val attachments: List<String> = emptyList(),
    /** Images actually sent to the model (photos, or frames from videos). */
    val images: List<ImageData> = emptyList(),
)

/** A JPEG/PNG ready to send to a vision model. */
data class ImageData(val mediaType: String, val base64: String)

data class ToolSpec(val name: String, val description: String, val schema: JsonObject)

data class LlmRequest(
    val model: String,
    val system: String,
    val messages: List<ChatMsg>,
    val tools: List<ToolSpec>,
    val maxTokens: Int = 4096,
)

data class LlmResponse(
    val text: String,
    val toolCalls: List<ToolCall>,
    val inputTokens: Int,
    val outputTokens: Int,
)

interface LlmProvider {
    suspend fun complete(request: LlmRequest): LlmResponse
    suspend fun listModels(): List<String>
}

private val toolCallsSerializer = ListSerializer(ToolCall.serializer())

fun MessageEntity.toolCalls(): List<ToolCall> =
    toolCallsJson?.let { runCatching { Json.decodeFromString(toolCallsSerializer, it) }.getOrNull() } ?: emptyList()

fun MessageEntity.attachmentList(): List<String> =
    attachments?.let { runCatching { Json.decodeFromString(ListSerializer(String.serializer()), it) }.getOrNull() } ?: emptyList()

fun MessageEntity.toChatMsg(): ChatMsg = ChatMsg(
    role = Role.valueOf(role),
    text = text,
    toolCalls = toolCalls(),
    toolCallId = toolCallId,
    toolName = toolName,
    attachments = attachmentList(),
)

fun ChatMsg.toEntity(projectId: Long): MessageEntity = MessageEntity(
    projectId = projectId,
    role = role.name,
    text = text,
    toolCallsJson = if (toolCalls.isEmpty()) null else Json.encodeToString(toolCallsSerializer, toolCalls),
    toolCallId = toolCallId,
    toolName = toolName,
    attachments = if (attachments.isEmpty()) null else Json.encodeToString(ListSerializer(String.serializer()), attachments),
)
