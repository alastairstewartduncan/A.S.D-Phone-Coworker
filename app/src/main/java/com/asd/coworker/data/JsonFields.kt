package com.asd.coworker.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Small JSON columns (id lists and tool-access maps). */
private val json = Json { ignoreUnknownKeys = true }
private val idList = ListSerializer(Long.serializer())
private val stringMap = MapSerializer(String.serializer(), String.serializer())

fun decodeIds(value: String?): List<Long> =
    value?.let { runCatching { json.decodeFromString(idList, it) }.getOrNull() } ?: emptyList()

fun encodeIds(ids: Collection<Long>): String = json.encodeToString(idList, ids.distinct())

fun decodeMap(value: String?): Map<String, String> =
    value?.let { runCatching { json.decodeFromString(stringMap, it) }.getOrNull() } ?: emptyMap()

fun encodeMap(map: Map<String, String>): String = json.encodeToString(stringMap, map)
