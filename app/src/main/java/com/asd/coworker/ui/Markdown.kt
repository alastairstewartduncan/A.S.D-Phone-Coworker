package com.asd.coworker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

private sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Paragraph(val text: String) : Block
    data class Bullet(val marker: String, val text: String, val indent: Int) : Block
    data class Code(val text: String) : Block
    data class Table(val rows: List<List<String>>) : Block
    data object Rule : Block
}

private fun parse(md: String): List<Block> {
    val blocks = mutableListOf<Block>()
    val lines = md.replace("\r", "").lines()
    var i = 0
    val para = StringBuilder()
    fun flush() {
        if (para.isNotBlank()) blocks += Block.Paragraph(para.toString().trim())
        para.clear()
    }
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        when {
            trimmed.startsWith("```") -> {
                flush()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    code.appendLine(lines[i]); i++
                }
                blocks += Block.Code(code.toString().trimEnd())
            }
            trimmed.startsWith("|") && trimmed.endsWith("|") -> {
                flush()
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    val cells = lines[i].trim().trim('|').split('|').map { it.trim() }
                    if (!cells.all { it.matches(Regex(":?-{2,}:?")) }) rows += cells
                    i++
                }
                i--
                blocks += Block.Table(rows)
            }
            Regex("^#{1,6} ").containsMatchIn(trimmed) -> {
                flush()
                val level = trimmed.takeWhile { it == '#' }.length
                blocks += Block.Heading(level, trimmed.drop(level).trim())
            }
            trimmed.matches(Regex("^(-{3,}|\\*{3,}|_{3,})$")) -> {
                flush(); blocks += Block.Rule
            }
            Regex("^\\s*([-*+]|\\d+[.)]) ").containsMatchIn(line) -> {
                flush()
                val indent = line.takeWhile { it == ' ' }.length / 2
                val m = Regex("^\\s*([-*+]|\\d+[.)]) (.*)$").find(line)!!
                val marker = m.groupValues[1].let { if (it in listOf("-", "*", "+")) "•" else it }
                blocks += Block.Bullet(marker, m.groupValues[2], indent)
            }
            trimmed.isEmpty() -> flush()
            else -> {
                if (para.isNotEmpty()) para.append('\n')
                para.append(line)
            }
        }
        i++
    }
    flush()
    return blocks
}

/** Inline styles: **bold**, *italic* / _italic_, `code`, [text](url). */
fun inline(text: String, codeBg: Color, link: Color): AnnotatedString = buildAnnotatedString {
    val pattern = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`|\\[([^\\]]+)]\\(([^)]+)\\)|(?<![\\w*])\\*(?!\\s)(.+?)(?<!\\s)\\*(?!\\w)|(?<!\\w)_(?!\\s)(.+?)(?<!\\s)_(?!\\w)")
    var last = 0
    for (m in pattern.findAll(text)) {
        append(text.substring(last, m.range.first))
        val g = m.groupValues
        when {
            g[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(g[1]) }
            g[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(g[2]) }
            g[3].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(g[3]) }
            g[4].isNotEmpty() -> withStyle(SpanStyle(color = link, textDecoration = TextDecoration.Underline)) { append(g[4]) }
            g[6].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[6]) }
            g[7].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[7]) }
        }
        last = m.range.last + 1
    }
    append(text.substring(last))
}

/** Renders a Markdown reply: headings, lists, tables, code blocks and inline styles. */
@Composable
fun MarkdownText(markdown: String, modifier: Modifier = Modifier) {
    val blocks = remember(markdown) { parse(markdown) }
    val codeBg = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
    val link = MaterialTheme.colorScheme.primary
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { b ->
            when (b) {
                is Block.Heading -> Text(
                    inline(b.text, codeBg, link),
                    style = when (b.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    },
                )
                is Block.Paragraph -> Text(inline(b.text, codeBg, link), style = MaterialTheme.typography.bodyLarge)
                is Block.Bullet -> Row(Modifier.padding(start = (b.indent * 14).dp)) {
                    Text(b.marker, Modifier.width(22.dp), style = MaterialTheme.typography.bodyLarge)
                    Text(inline(b.text, codeBg, link), style = MaterialTheme.typography.bodyLarge)
                }
                is Block.Code -> Text(
                    b.text,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(codeBg, RoundedCornerShape(8.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(8.dp),
                )
                is Block.Table -> Column(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .background(codeBg, RoundedCornerShape(8.dp))
                        .padding(6.dp)
                ) {
                    val cols = b.rows.maxOfOrNull { it.size } ?: 0
                    b.rows.forEachIndexed { r, row ->
                        Row {
                            (0 until cols).forEach { c ->
                                Text(
                                    inline(row.getOrElse(c) { "" }, codeBg, link),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (r == 0) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.width(130.dp).padding(4.dp),
                                )
                            }
                        }
                    }
                }
                Block.Rule -> Text("—", color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}
