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

    private fun typeface(font: String?, bold: Boolean): Typeface {
        val f = font.orEmpty().lowercase()
        val family = when {
            listOf("georgia", "garamond", "times", "cambria", "serif", "playfair", "merriweather").any { it in f } && "sans" !in f -> Typeface.SERIF
            listOf("condensed", "narrow").any { it in f } -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            listOf("consolas", "mono", "courier").any { it in f } -> Typeface.MONOSPACE
            else -> Typeface.SANS_SERIF
        }
        return Typeface.create(family, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    /** A4 PDF with headings, bullets, real tables and page numbers, styled with the brand when given. */
    fun toPdf(markdown: String, title: String, target: File, brand: BrandPack? = null, logo: File? = null) {
        val doc = PdfDocument()
        val w = 595; val h = 842; val margin = 50f
        val width = (w - 2 * margin).toInt()
        val primary = brand?.primaryInt ?: Color.rgb(15, 27, 45)
        val secondary = brand?.secondaryInt ?: Color.rgb(15, 27, 45)
        val accent = brand?.accentInt ?: Color.rgb(79, 123, 255)
        val textColour = brand?.textInt ?: Color.BLACK
        val logoBmp = logo?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
        var pageNo = 0
        var page: PdfDocument.Page? = null
        var y = 0f
        fun finishPage() {
            page?.let { p ->
                val footer = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 8.5f; color = Color.GRAY; typeface = typeface(brand?.bodyFont, false) }
                val left = listOfNotNull(brand?.footer?.takeIf { it.isNotBlank() }, title).joinToString(" · ")
                p.canvas.drawText(left, margin, h - 25f, footer)
                val right = "Page $pageNo"
                p.canvas.drawText(right, w - margin - footer.measureText(right), h - 25f, footer)
                if (brand != null) p.canvas.drawRect(margin, h - 38f, w - margin, h - 37f, android.graphics.Paint().apply { color = accent })
                doc.finishPage(p)
            }
            page = null
        }
        fun newPage() {
            finishPage()
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pageNo).create())
            y = margin
            logoBmp?.let { bmp ->
                val lh = if (pageNo == 1) 44f else 24f
                val lw = lh * bmp.width / bmp.height
                page!!.canvas.drawBitmap(bmp, null, android.graphics.RectF(w - margin - lw, 22f, w - margin, 22f + lh), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                if (pageNo > 1) y = maxOf(y, 22f + lh + 12f)
            }
        }
        fun layout(text: String, size: Float, bold: Boolean, mono: Boolean, color: Int, heading: Boolean, wide: Int): StaticLayout {
            val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                textSize = size; this.color = color
                typeface = if (mono) Typeface.MONOSPACE else typeface(if (heading) brand?.headingFont else brand?.bodyFont, bold)
            }
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, wide.coerceAtLeast(20))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(2f, 1f).build()
        }
        fun draw(text: String, size: Float, bold: Boolean = false, indent: Float = 0f, mono: Boolean = false,
                 color: Int = textColour, gap: Float = 6f, heading: Boolean = false) {
            val l = layout(text, size, bold, mono, color, heading, (width - indent).toInt())
            if (y + l.height > h - margin) newPage()
            val c = page!!.canvas
            c.save(); c.translate(margin + indent, y); l.draw(c); c.restore()
            y += l.height + gap
        }
        fun drawRow(cells: List<String>, header: Boolean, cols: Int) {
            val colW = width / cols.coerceAtLeast(1)
            val pad = 4f
            val ls = (0 until cols).map { i ->
                layout(cells.getOrElse(i) { "" }, if (header) 9.5f else 9f, header, false,
                    if (header && brand != null) Color.WHITE else textColour, false, (colW - 2 * pad).toInt())
            }
            val rowH = (ls.maxOf { it.height } + 2 * pad)
            if (y + rowH > h - margin) newPage()
            val c = page!!.canvas
            val border = android.graphics.Paint().apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 0.6f; color = Color.LTGRAY }
            ls.forEachIndexed { i, l ->
                val x = margin + i * colW
                if (header) c.drawRect(x, y, x + colW, y + rowH, android.graphics.Paint().apply {
                    color = if (brand != null) primary else Color.rgb(235, 239, 245)
                })
                c.drawRect(x, y, x + colW, y + rowH, border)
                c.save(); c.translate(x + pad, y + pad); l.draw(c); c.restore()
            }
            y += rowH
        }
        newPage()
        if (logoBmp != null) y = maxOf(y, 22f + 44f + 14f)
        draw(title, 22f, bold = true, color = primary, gap = 4f, heading = true)
        brand?.tagline?.takeIf { it.isNotBlank() }?.let { draw(it, 11f, color = secondary, gap = 4f) }
        page!!.canvas.drawRect(margin, y, margin + 60f, y + 3f, android.graphics.Paint().apply { color = accent })
        y += 14f
        val lines = parse(markdown)
        var i = 0
        while (i < lines.size) {
            when (val line = lines[i]) {
                is Line.Heading -> { y += 6f; draw(line.text, when (line.level) { 1 -> 17f; 2 -> 14.5f; else -> 12.5f }, bold = true,
                    color = if (line.level == 1) primary else secondary, heading = true) }
                is Line.Bullet -> draw("${line.ordered ?: "•"}  ${line.text}", 10.5f, indent = 12f, gap = 3f)
                is Line.Para -> draw(line.text, 10.5f)
                is Line.Code -> draw(line.text, 8.5f, mono = true)
                is Line.Row -> {
                    var j = i
                    val rows = mutableListOf<Line.Row>()
                    while (j < lines.size && lines[j] is Line.Row) { rows += lines[j] as Line.Row; j++ }
                    val cols = rows.maxOf { it.cells.size }
                    rows.forEach { drawRow(it.cells, it.header, cols) }
                    y += 8f
                    i = j
                    continue
                }
            }
            i++
        }
        finishPage()
        target.parentFile?.mkdirs()
        target.outputStream().use { doc.writeTo(it) }
        doc.close()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Word document (.docx) with headings, bullets and real tables; brand fonts, colours, logo header and footer when given. */
    fun toDocx(markdown: String, title: String, brand: BrandPack? = null, logo: File? = null): ByteArray {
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
        val primary = brand?.word(brand.primary) ?: "0F1B2D"
        val secondary = brand?.word(brand.secondary) ?: "0F1B2D"
        val textC = brand?.word(brand.text) ?: "000000"
        val headFont = esc(brand?.headingFont ?: "Calibri")
        val bodyFont = esc(brand?.bodyFont ?: "Calibri")
        p(title, "Title")
        brand?.tagline?.takeIf { it.isNotBlank() }?.let { p(it, "Subtitle") }
        val lines = parse(markdown)
        var i = 0
        while (i < lines.size) {
            when (val l = lines[i]) {
                is Line.Heading -> p(l.text, "Heading${l.level.coerceAtMost(3)}")
                is Line.Bullet -> p("${l.ordered ?: "•"} ${l.text}", "ListParagraph")
                is Line.Para -> p(l.text)
                is Line.Code -> l.text.lines().forEach { p(it, mono = true) }
                is Line.Row -> {
                    body.append("<w:tbl><w:tblPr><w:tblStyle w:val=\"TableGrid\"/><w:tblW w:w=\"5000\" w:type=\"pct\"/>" +
                        "<w:tblBorders><w:top w:val=\"single\" w:sz=\"4\" w:color=\"BFBFBF\"/><w:left w:val=\"single\" w:sz=\"4\" w:color=\"BFBFBF\"/><w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"BFBFBF\"/>" +
                        "<w:right w:val=\"single\" w:sz=\"4\" w:color=\"BFBFBF\"/><w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"BFBFBF\"/><w:insideV w:val=\"single\" w:sz=\"4\" w:color=\"BFBFBF\"/></w:tblBorders></w:tblPr>")
                    while (i < lines.size && lines[i] is Line.Row) {
                        val row = lines[i] as Line.Row
                        body.append("<w:tr>")
                        row.cells.forEach { cell ->
                            val shade = if (row.header) "<w:tcPr><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"${if (brand != null) primary else "EBEFF5"}\"/></w:tcPr>" else ""
                            val rpr = if (row.header) "<w:rPr><w:b/>${if (brand != null) "<w:color w:val=\"FFFFFF\"/>" else ""}</w:rPr>" else ""
                            body.append("<w:tc>$shade<w:p><w:r>$rpr<w:t xml:space=\"preserve\">${esc(cell)}</w:t></w:r></w:p></w:tc>")
                        }
                        body.append("</w:tr>")
                        i++
                    }
                    body.append("</w:tbl><w:p/>")
                    continue
                }
            }
            i++
        }
        val logoBytes = logo?.takeIf { it.exists() }?.readBytes()
        val logoBmp = logo?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
        val headerXml = if (logoBytes != null && logoBmp != null) {
            val cy = 457200L // 0.5 inch tall
            val cx = cy * logoBmp.width / logoBmp.height
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:hdr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><w:p><w:pPr><w:jc w:val="right"/></w:pPr><w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="$cx" cy="$cy"/><wp:docPr id="1" name="Logo"/><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="1" name="logo.png"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="rIdLogo"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p></w:hdr>"""
        } else null
        val footerText = listOfNotNull(brand?.footer?.takeIf { it.isNotBlank() }, title).joinToString(" · ")
        val footerXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:ftr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:p><w:pPr><w:pBdr><w:top w:val="single" w:sz="6" w:color="${brand?.word(brand.accent) ?: "BFBFBF"}"/></w:pBdr><w:tabs><w:tab w:val="right" w:pos="9638"/></w:tabs></w:pPr><w:r><w:rPr><w:color w:val="7F7F7F"/><w:sz w:val="16"/></w:rPr><w:t xml:space="preserve">${esc(footerText)}</w:t></w:r><w:r><w:rPr><w:color w:val="7F7F7F"/><w:sz w:val="16"/></w:rPr><w:tab/><w:t xml:space="preserve">Page </w:t></w:r><w:r><w:rPr><w:color w:val="7F7F7F"/><w:sz w:val="16"/></w:rPr><w:fldSimple w:instr="PAGE"><w:r><w:t>1</w:t></w:r></w:fldSimple></w:r></w:p></w:ftr>"""
        val headerRef = if (headerXml != null) "<w:headerReference w:type=\"default\" r:id=\"rIdHdr\"/>" else ""
        val document = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><w:body>$body<w:sectPr>$headerRef<w:footerReference w:type="default" r:id="rIdFtr"/><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="567" w:footer="567"/></w:sectPr></w:body></w:document>"""
        val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="$bodyFont" w:hAnsi="$bodyFont" w:cs="$bodyFont"/><w:color w:val="$textC"/><w:sz w:val="22"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>
<w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:pPr><w:spacing w:after="60"/></w:pPr><w:rPr><w:rFonts w:ascii="$headFont" w:hAnsi="$headFont"/><w:b/><w:color w:val="$primary"/><w:sz w:val="48"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Subtitle"><w:name w:val="Subtitle"/><w:rPr><w:rFonts w:ascii="$headFont" w:hAnsi="$headFont"/><w:color w:val="$secondary"/><w:sz w:val="26"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:pPr><w:keepNext/><w:spacing w:before="320" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:rFonts w:ascii="$headFont" w:hAnsi="$headFont"/><w:b/><w:color w:val="$primary"/><w:sz w:val="32"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:pPr><w:keepNext/><w:spacing w:before="240" w:after="80"/><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:rFonts w:ascii="$headFont" w:hAnsi="$headFont"/><w:b/><w:color w:val="$secondary"/><w:sz w:val="27"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:pPr><w:keepNext/><w:outlineLvl w:val="2"/></w:pPr><w:rPr><w:rFonts w:ascii="$headFont" w:hAnsi="$headFont"/><w:b/><w:color w:val="$secondary"/><w:sz w:val="24"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="ListParagraph"><w:name w:val="List Paragraph"/><w:pPr><w:ind w:left="360"/><w:spacing w:after="60"/></w:pPr></w:style>
<w:style w:type="table" w:styleId="TableGrid"><w:name w:val="Table Grid"/><w:tblPr><w:tblCellMar><w:top w:w="60" w:type="dxa"/><w:left w:w="100" w:type="dxa"/><w:bottom w:w="60" w:type="dxa"/><w:right w:w="100" w:type="dxa"/></w:tblCellMar></w:tblPr></w:style>
</w:styles>"""
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(name: String, content: String) { z.putNextEntry(ZipEntry(name)); z.write(content.toByteArray()); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/word/footer1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml"/>${if (headerXml != null) "<Override PartName=\"/word/header1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml\"/>" else ""}</Types>""")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
            put("word/_rels/document.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/><Relationship Id="rIdFtr" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer" Target="footer1.xml"/>${if (headerXml != null) "<Relationship Id=\"rIdHdr\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/header\" Target=\"header1.xml\"/>" else ""}</Relationships>""")
            put("word/document.xml", document)
            put("word/styles.xml", styles)
            put("word/footer1.xml", footerXml)
            if (headerXml != null && logoBytes != null) {
                put("word/header1.xml", headerXml)
                put("word/_rels/header1.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rIdLogo" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/logo.png"/></Relationships>""")
                z.putNextEntry(ZipEntry("word/media/logo.png")); z.write(logoBytes); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** A self-contained, branded web page (logo embedded), good for sharing or printing to PDF from a browser. */
    fun toHtml(markdown: String, title: String, brand: BrandPack? = null, logo: File? = null): String {
        val b = brand ?: BrandPack(name = "", primary = "#0F1B2D", secondary = "#334E68", accent = "#4F7BFF")
        val logoTag = logo?.takeIf { it.exists() }?.let {
            "<img class=\"logo\" alt=\"logo\" src=\"data:image/png;base64,${android.util.Base64.encodeToString(it.readBytes(), android.util.Base64.NO_WRAP)}\">"
        }.orEmpty()
        val html = StringBuilder()
        val lines = parse(markdown)
        var i = 0
        var inList = false
        fun closeList() { if (inList) { html.append("</ul>"); inList = false } }
        while (i < lines.size) {
            when (val l = lines[i]) {
                is Line.Heading -> { closeList(); val n = (l.level + 1).coerceAtMost(4); html.append("<h$n>${esc(l.text)}</h$n>") }
                is Line.Bullet -> { if (!inList) { html.append("<ul>"); inList = true }; html.append("<li>${esc(l.text)}</li>") }
                is Line.Para -> { closeList(); html.append("<p>${esc(l.text)}</p>") }
                is Line.Code -> { closeList(); html.append("<pre>${esc(l.text)}</pre>") }
                is Line.Row -> {
                    closeList(); html.append("<table>")
                    while (i < lines.size && lines[i] is Line.Row) {
                        val r = lines[i] as Line.Row
                        val tag = if (r.header) "th" else "td"
                        html.append("<tr>").append(r.cells.joinToString("") { "<$tag>${esc(it)}</$tag>" }).append("</tr>")
                        i++
                    }
                    html.append("</table>"); continue
                }
            }
            i++
        }
        closeList()
        val footer = listOfNotNull(b.footer.takeIf { it.isNotBlank() }, title).joinToString(" · ")
        return """<!DOCTYPE html><html lang="en-GB"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)}</title><style>
:root{--p:${b.primary};--s:${b.secondary};--a:${b.accent};--t:${b.text};--bg:${b.background}}
body{margin:0;background:var(--bg);color:var(--t);font:16px/1.6 '${b.bodyFont}',system-ui,sans-serif}
main{max-width:860px;margin:0 auto;padding:40px 24px}
header{display:flex;justify-content:space-between;align-items:flex-start;gap:16px;border-bottom:3px solid var(--a);padding-bottom:16px;margin-bottom:24px}
h1{font-family:'${b.headingFont}',system-ui,sans-serif;color:var(--p);margin:0;font-size:2rem;line-height:1.2}
.tag{color:var(--s);margin:4px 0 0}
h2{font-family:'${b.headingFont}',system-ui,sans-serif;color:var(--p);margin-top:2em}
h3,h4{font-family:'${b.headingFont}',system-ui,sans-serif;color:var(--s)}
.logo{max-height:56px;max-width:200px}
table{border-collapse:collapse;width:100%;margin:16px 0;font-size:.92rem}
th{background:var(--p);color:#fff;text-align:left}th,td{border:1px solid #d0d7de;padding:6px 10px;vertical-align:top}
tr:nth-child(even) td{background:rgba(0,0,0,.03)}
pre{background:#f4f6f8;padding:12px;border-radius:6px;overflow:auto}
footer{margin-top:48px;border-top:1px solid #d0d7de;padding-top:12px;color:#6b7785;font-size:.85rem}
@media print{main{padding:0}}
</style></head><body><main><header><div><h1>${esc(title)}</h1>${if (b.tagline.isNotBlank()) "<p class=\"tag\">${esc(b.tagline)}</p>" else ""}</div>$logoTag</header>
$html<footer>${esc(footer)}</footer></main></body></html>"""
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
