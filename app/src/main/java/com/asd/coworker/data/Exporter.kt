package com.asd.coworker.data

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Turns Markdown notes into PDF or Word files, and shares files with other apps. */
object Exporter {
    private sealed interface Line {
        data class Heading(val level: Int, val text: String) : Line
        data class Bullet(val text: String, val ordered: String?) : Line
        data class Para(val text: String) : Line
        data class Row(val cells: List<String>, val header: Boolean) : Line
        data class Code(val text: String) : Line
    }

    private fun clean(s: String) = s.replace(Regex("\\*\\*(.+?)\\*\\*"), "$1").replace(Regex("`([^`]+)`"), "$1")
        .replace(Regex("\\[([^]]+)]\\(([^)]+)\\)"), "$1 ($2)").replace(Regex("(?<!\\w)[*_](\\S.*?\\S|\\S)[*_](?!\\w)"), "$1")

    private fun parse(md: String): List<Line> {
        val out = mutableListOf<Line>()
        var inCode = false
        val code = StringBuilder()
        var tableRows = 0
        for (raw in md.replace("\r", "").lines()) {
            val t = raw.trim()
            if (t.startsWith("```")) {
                if (inCode) { out += Line.Code(code.toString().trimEnd()); code.clear() }
                inCode = !inCode; continue
            }
            if (inCode) { code.appendLine(raw); continue }
            if (t.startsWith("|")) {
                val cells = t.trim('|').split('|').map { clean(it.trim()) }
                if (cells.all { it.matches(Regex(":?-{2,}:?")) }) continue
                out += Line.Row(cells, tableRows == 0); tableRows++; continue
            } else tableRows = 0
            when {
                t.isEmpty() -> {}
                Regex("^#{1,6} ").containsMatchIn(t) -> out += Line.Heading(t.takeWhile { it == '#' }.length, clean(t.trimStart('#').trim()))
                Regex("^[-*+] ").containsMatchIn(t) -> out += Line.Bullet(clean(t.drop(2)), null)
                Regex("^\\d+[.)] ").containsMatchIn(t) -> out += Line.Bullet(clean(t.substringAfter(' ')), t.substringBefore(' '))
                else -> out += Line.Para(clean(t))
            }
        }
        return out
    }

    /** A4 PDF with headings, bullets, tables and page numbers. */
    fun toPdf(markdown: String, title: String, target: File) {
        val doc = PdfDocument()
        val w = 595; val h = 842; val margin = 50f
        val width = (w - 2 * margin).toInt()
        var pageNo = 0
        var page: PdfDocument.Page? = null
        var y = 0f
        fun finishPage() {
            page?.let { p ->
                val footer = TextPaint().apply { textSize = 9f; color = Color.GRAY }
                p.canvas.drawText("$title · page $pageNo", margin, h - 25f, footer)
                doc.finishPage(p)
            }
            page = null
        }
        fun newPage() {
            finishPage()
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pageNo).create())
            y = margin
        }
        fun draw(text: String, size: Float, bold: Boolean = false, indent: Float = 0f, mono: Boolean = false, color: Int = Color.BLACK, gap: Float = 6f) {
            val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                textSize = size; this.color = color
                typeface = when {
                    mono -> Typeface.MONOSPACE
                    bold -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    else -> Typeface.DEFAULT
                }
            }
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, (width - indent).toInt())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(2f, 1f).build()
            if (y + layout.height > h - margin) newPage()
            val c = page!!.canvas
            c.save(); c.translate(margin + indent, y); layout.draw(c); c.restore()
            y += layout.height + gap
        }
        newPage()
        draw(title, 22f, bold = true, gap = 14f)
        for (line in parse(markdown)) when (line) {
            is Line.Heading -> { y += 6f; draw(line.text, when (line.level) { 1 -> 18f; 2 -> 15f; else -> 13f }, bold = true, color = Color.rgb(15, 27, 45)) }
            is Line.Bullet -> draw("${line.ordered ?: "•"}  ${line.text}", 11f, indent = 12f, gap = 3f)
            is Line.Para -> draw(line.text, 11f)
            is Line.Code -> draw(line.text, 9f, mono = true)
            is Line.Row -> draw(line.cells.joinToString("  |  "), if (line.header) 10f else 9.5f, bold = line.header, gap = 2f)
        }
        finishPage()
        target.parentFile?.mkdirs()
        target.outputStream().use { doc.writeTo(it) }
        doc.close()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** Minimal but valid Word document (.docx) with headings, bullets and real tables. */
    fun toDocx(markdown: String, title: String): ByteArray {
        val body = StringBuilder()
        fun p(text: String, style: String? = null, bold: Boolean = false, mono: Boolean = false) {
            body.append("<w:p>")
            style?.let { body.append("<w:pPr><w:pStyle w:val=\"$it\"/></w:pPr>") }
            body.append("<w:r>")
            if (bold || mono) {
                body.append("<w:rPr>")
                if (bold) body.append("<w:b/>")
                if (mono) body.append("<w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/>")
                body.append("</w:rPr>")
            }
            body.append("<w:t xml:space=\"preserve\">${esc(text)}</w:t></w:r></w:p>")
        }
        p(title, "Title")
        val lines = parse(markdown)
        var i = 0
        while (i < lines.size) {
            when (val l = lines[i]) {
                is Line.Heading -> p(l.text, "Heading${l.level.coerceAtMost(3)}")
                is Line.Bullet -> p("${l.ordered ?: "•"} ${l.text}", "ListParagraph")
                is Line.Para -> p(l.text)
                is Line.Code -> l.text.lines().forEach { p(it, mono = true) }
                is Line.Row -> {
                    body.append("<w:tbl><w:tblPr><w:tblStyle w:val=\"TableGrid\"/><w:tblW w:w=\"0\" w:type=\"auto\"/>" +
                        "<w:tblBorders><w:top w:val=\"single\" w:sz=\"4\"/><w:left w:val=\"single\" w:sz=\"4\"/><w:bottom w:val=\"single\" w:sz=\"4\"/>" +
                        "<w:right w:val=\"single\" w:sz=\"4\"/><w:insideH w:val=\"single\" w:sz=\"4\"/><w:insideV w:val=\"single\" w:sz=\"4\"/></w:tblBorders></w:tblPr>")
                    while (i < lines.size && lines[i] is Line.Row) {
                        val row = lines[i] as Line.Row
                        body.append("<w:tr>")
                        row.cells.forEach { cell ->
                            body.append("<w:tc><w:p><w:r>${if (row.header) "<w:rPr><w:b/></w:rPr>" else ""}<w:t xml:space=\"preserve\">${esc(cell)}</w:t></w:r></w:p></w:tc>")
                        }
                        body.append("</w:tr>")
                        i++
                    }
                    body.append("</w:tbl>")
                    continue
                }
            }
            i++
        }
        val document = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134"/></w:sectPr></w:body></w:document>"""
        val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/><w:sz w:val="22"/></w:rPr></w:rPrDefault></w:docDefaults>
<w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:rPr><w:b/><w:sz w:val="44"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:pPr><w:spacing w:before="240"/></w:pPr><w:rPr><w:b/><w:color w:val="0F1B2D"/><w:sz w:val="32"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:pPr><w:spacing w:before="200"/></w:pPr><w:rPr><w:b/><w:color w:val="0F1B2D"/><w:sz w:val="28"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:rPr><w:b/><w:sz w:val="24"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="ListParagraph"><w:name w:val="List Paragraph"/><w:pPr><w:ind w:left="360"/></w:pPr></w:style>
<w:style w:type="table" w:styleId="TableGrid"><w:name w:val="Table Grid"/></w:style>
</w:styles>"""
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, content: String) { z.putNextEntry(ZipEntry(name)); z.write(content.toByteArray()); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/></Types>""")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
            put("word/_rels/document.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")
            put("word/document.xml", document)
            put("word/styles.xml", styles)
        }
        return out.toByteArray()
    }

    /** Opens the share sheet for a file (email, WhatsApp, Drive, Teams…). */
    fun share(context: Context, file: File, subject: String = file.name) {
        val type = when (file.extension.lowercase()) {
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "md", "txt", "csv" -> "text/plain"
            "zip", "asdproject" -> "application/zip"
            "jpg", "jpeg", "png" -> "image/*"
            "mp4" -> "video/*"
            "m4a" -> "audio/*"
            else -> "*/*"
        }
        val send = Intent(Intent.ACTION_SEND).setType(type)
            .putExtra(Intent.EXTRA_STREAM, Media.uriFor(context, file))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
