package com.asd.coworker.ui

import java.util.Locale

/** 950 → "950", 12_345 → "12.3k", 2_400_000 → "2.4M" */
fun fmtTokens(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.UK, "%.1fM", n / 1_000_000.0)
    n >= 10_000 -> String.format(Locale.UK, "%.1fk", n / 1_000.0)
    else -> String.format(Locale.UK, "%,d", n)
}

fun usageLine(tokensIn: Long, tokensOut: Long, estimated: Boolean = false): String {
    val approx = if (estimated) "≈" else ""
    return "$approx${fmtTokens(tokensIn + tokensOut)} tokens ($approx${fmtTokens(tokensIn)} in · $approx${fmtTokens(tokensOut)} out)"
}

/** Nano counts are estimates: it runs on the phone and doesn't report usage. */
fun isEstimated(provider: String) = provider.startsWith("On-device")

fun sourceLabel(source: String) = when (source) {
    "chat" -> "Chat"
    "scheduled" -> "Scheduled tasks"
    "workflow" -> "Workflows"
    "draft" -> "AI drafting (agents & skills)"
    "meeting" -> "Meetings (live assistant & notes)"
    "nudge" -> "Daily nudges"
    "team" -> "Agent teams (helpers)"
    else -> source.replaceFirstChar { it.uppercase() }
}
