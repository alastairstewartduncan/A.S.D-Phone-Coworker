package com.asd.coworker.ui

import java.util.Locale

/** 950 → "950", 12_345 → "12.3k", 2_400_000 → "2.4M" */
fun fmtTokens(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.UK, "%.1fM", n / 1_000_000.0)
    n >= 10_000 -> String.format(Locale.UK, "%.1fk", n / 1_000.0)
    else -> String.format(Locale.UK, "%,d", n)
}

fun usageLine(tokensIn: Long, tokensOut: Long): String =
    if (tokensIn == 0L && tokensOut == 0L) "on-device, not counted"
    else "${fmtTokens(tokensIn + tokensOut)} tokens (${fmtTokens(tokensIn)} in · ${fmtTokens(tokensOut)} out)"
