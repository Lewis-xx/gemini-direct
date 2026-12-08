package com.geminidirect.app.domain

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

data class PreparedDocument(
    val uploadFile: File,
    val mimeType: String,
    val attachmentType: String, // "image" | "audio" | "pdf" | "doc" | "sheet" | "slide" | "text"
    val extractedPreviewNote: String? = null
)

/**
 * 将 Office 文档（.docx / .xlsx / .pptx）及常见文本/代码文件转换为 Gemini 原生支持的高精度格式，
 * 同时保留 PDF、图片、音频、视频原生直传能力。零外部依赖，基于 Android/JDK 内置 ZipFile + SAXParser。
 */
object DocumentProcessor {

    private val textCodeExtensions = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "jsonl", "xml", "html", "htm",
        "yaml", "yml", "toml", "ini", "cfg", "conf", "log", "sql",
        "py", "js", "ts", "tsx", "jsx", "java", "kt", "kts", "c", "cpp", "h", "hpp",
        "cs", "go", "rs", "rb", "php", "sh", "bash", "ps1", "bat", "css", "scss", "dart", "swift"
    )

    fun prepareForGemini(
        localFile: File,
        displayName: String,
        detectedMime: String?,
        outputDir: File
    ): PreparedDocument {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val mime = (detectedMime ?: "").lowercase()

        // 1. Native media & PDF supported directly by Gemini
        if (mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic")) {
            val safeMime = if (mime.startsWith("image/")) mime else "image/jpeg"
            return PreparedDocument(localFile, safeMime, "image")
        }
        if (mime.startsWith("audio/") || ext in setOf("mp3", "m4a", "wav", "ogg", "flac", "aac", "amr")) {
            val safeMime = if (mime.startsWith("audio/")) mime else "audio/mp4"
            return PreparedDocument(localFile, safeMime, "audio")
        }
        if (mime.startsWith("video/") || ext in setOf("mp4", "mov", "webm", "mkv")) {
            val safeMime = if (mime.startsWith("video/")) mime else "video/mp4"
            return PreparedDocument(localFile, safeMime, "pdf")
        }
        if (mime == "application/pdf" || ext == "pdf") {
            return PreparedDocument(localFile, "application/pdf", "pdf")
        }

        // 2. Office OpenXML formats (.docx, .xlsx, .pptx) -> structured UTF-8 text
        if (ext == "docx" || mime.contains("wordprocessingml")) {
            val text = extractDocx(localFile)
            val out = writeExtractedText(outputDir, displayName, "Word 文档 ($displayName)", text)
            return PreparedDocument(out, "text/plain", "doc", "已解析 Word 文档")
        }
        if (ext == "xlsx" || mime.contains("spreadsheetml")) {
            val text = extractXlsx(localFile)
            val out = writeExtractedText(outputDir, displayName, "Excel 表格 ($displayName)", text)
            return PreparedDocument(out, "text/plain", "sheet", "已解析 Excel 表格")
        }
        if (ext == "pptx" || mime.contains("presentationml")) {
            val text = extractPptx(localFile)
            val out = writeExtractedText(outputDir, displayName, "PowerPoint 演示文稿 ($displayName)", text)
            return PreparedDocument(out, "text/plain", "slide", "已解析 PPT 幻灯片")
        }

        // 3. Legacy binary Office (.doc / .xls / .ppt) best-effort text extraction
        if (ext in setOf("doc", "xls", "ppt")) {
            val text = extractLegacyBinaryText(localFile)
            require(text.isNotBlank()) {
                "旧版 .$ext 二进制格式无法直接解析，请先另存为 .${ext}x 或 .pdf 后上传。"
            }
            val attType = when (ext) {
                "xls" -> "sheet"
                "ppt" -> "slide"
                else -> "doc"
            }
            val out = writeExtractedText(outputDir, displayName, "旧版 Office 文档 ($displayName)", text)
            return PreparedDocument(out, "text/plain", attType, "已提取旧版文档文本")
        }

        // 4. Plain text, CSV, Markdown, JSON, source code -> normalize to text/plain or text/csv
        if (mime.startsWith("text/") || mime == "application/json" || ext in textCodeExtensions) {
            val targetMime = if (ext == "csv" || mime == "text/csv") "text/csv" else "text/plain"
            return PreparedDocument(localFile, targetMime, "text")
        }

        // 5. Fallback: check if UTF-8 readable text
        val isLikelyText = runCatching {
            val raw = localFile.readBytes()
            val nonPrintable = raw.take(512).count { b ->
                val c = b.toInt() and 0xFF
                c == 0 || c < 9 || (c in 14..31)
            }
            nonPrintable < 10
        }.getOrDefault(false)

        if (isLikelyText) {
            return PreparedDocument(localFile, "text/plain", "text")
        }

        throw IllegalArgumentException(
            "暂不支持该二进制文件（.$ext）。支持：Word(.docx/.doc)、Excel(.xlsx/.xls)、PPT(.pptx/.ppt)、PDF、TXT/MD/CSV/JSON/代码、图片、音频、视频。"
        )
    }

    private fun writeExtractedText(outputDir: File, displayName: String, header: String, content: String): File {
        outputDir.mkdirs()
        val safeBase = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40)
        val outFile = File(outputDir, "extracted_${System.currentTimeMillis()}_$safeBase.txt")
        val finalText = buildString {
            append("# ").append(header).append("\n\n")
            append(content.ifBlank { "（该文档未提取到文字内容，可能仅包含扫描图片。）" })
        }
        outFile.writeText(finalText, Charsets.UTF_8)
        return outFile
    }

    // ---------- DOCX Parser ----------

    fun extractDocx(file: File): String {
        val sb = StringBuilder()
        ZipFile(file).use { zip ->
            val entries = zip.entries().toList()
                .filter { e ->
                    !e.isDirectory && (
                        e.name == "word/document.xml" ||
                            e.name.matches(Regex("word/header\\d+\\.xml")) ||
                            e.name.matches(Regex("word/footer\\d+\\.xml"))
                        )
                }
                .sortedBy { if (it.name == "word/document.xml") 0 else 1 }

            for (entry in entries) {
                zip.getInputStream(entry).use { parseWordXml(it, sb) }
            }
        }
        return sb.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun parseWordXml(stream: InputStream, sb: StringBuilder) {
        parseSax(stream, object : DefaultHandler() {
            var inText = false
            var inTableCell = false

            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                when (stripNs(qName, localName)) {
                    "tc" -> inTableCell = true
                    "tab" -> sb.append('\t')
                    "br" -> sb.append('\n')
                    "t" -> inText = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inText) sb.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                when (stripNs(qName, localName)) {
                    "t" -> inText = false
                    "tc" -> {
                        inTableCell = false
                        sb.append(" | ")
                    }
                    "tr" -> sb.append('\n')
                    "p" -> if (!inTableCell) sb.append('\n') else sb.append(' ')
                }
            }
        })
    }

    // ---------- XLSX Parser ----------

    fun extractXlsx(file: File): String {
        val sb = StringBuilder()
        ZipFile(file).use { zip ->
            val sharedStrings = zip.getEntry("xl/sharedStrings.xml")?.let { entry ->
                zip.getInputStream(entry).use { parseSharedStrings(it) }
            } ?: emptyList()

            val sheetNames = zip.getEntry("xl/workbook.xml")?.let { entry ->
                zip.getInputStream(entry).use { parseWorkbookSheetNames(it) }
            } ?: emptyList()

            val sheetEntries = zip.entries().toList()
                .filter { !it.isDirectory && it.name.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
                .sortedBy {
                    Regex("sheet(\\d+)\\.xml").find(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: 999
                }

            sheetEntries.forEachIndexed { idx, entry ->
                val title = sheetNames.getOrNull(idx) ?: "Sheet${idx + 1}"
                sb.append("## 工作表: ").append(title).append("\n")
                zip.getInputStream(entry).use { parseWorksheetXml(it, sharedStrings, sb) }
                sb.append("\n")
            }
        }
        return sb.toString().trim()
    }

    private fun parseSharedStrings(stream: InputStream): List<String> {
        val list = mutableListOf<String>()
        parseSax(stream, object : DefaultHandler() {
            var inSi = false
            var inT = false
            val buf = StringBuilder()

            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                when (stripNs(qName, localName)) {
                    "si" -> {
                        inSi = true
                        buf.clear()
                    }
                    "t" -> if (inSi) inT = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inT) buf.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                when (stripNs(qName, localName)) {
                    "t" -> inT = false
                    "si" -> {
                        list.add(buf.toString())
                        inSi = false
                    }
                }
            }
        })
        return list
    }

    private fun parseWorkbookSheetNames(stream: InputStream): List<String> {
        val names = mutableListOf<String>()
        parseSax(stream, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                if (stripNs(qName, localName) == "sheet") {
                    val n = attributes?.getValue("name")
                    if (!n.isNullOrBlank()) names.add(n)
                }
            }
        })
        return names
    }

    private fun parseWorksheetXml(stream: InputStream, sharedStrings: List<String>, sb: StringBuilder) {
        parseSax(stream, object : DefaultHandler() {
            var cellType: String? = null
            var inVal = false
            var inInlineT = false
            val cellBuf = StringBuilder()
            val rowValues = mutableListOf<String>()

            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                when (stripNs(qName, localName)) {
                    "row" -> rowValues.clear()
                    "c" -> {
                        cellType = attributes?.getValue("t")
                        cellBuf.clear()
                    }
                    "v" -> inVal = true
                    "t" -> inInlineT = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inVal || inInlineT) cellBuf.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                when (stripNs(qName, localName)) {
                    "v" -> inVal = false
                    "t" -> inInlineT = false
                    "c" -> {
                        val raw = cellBuf.toString()
                        val resolved = if (cellType == "s") {
                            raw.toIntOrNull()?.let { sharedStrings.getOrNull(it) } ?: raw
                        } else {
                            raw
                        }
                        rowValues.add(resolved.replace("\n", " ").trim())
                    }
                    "row" -> {
                        if (rowValues.any { it.isNotEmpty() }) {
                            sb.append("| ").append(rowValues.joinToString(" | ")).append(" |\n")
                        }
                    }
                }
            }
        })
    }

    // ---------- PPTX Parser ----------

    fun extractPptx(file: File): String {
        val sb = StringBuilder()
        ZipFile(file).use { zip ->
            val slideEntries = zip.entries().toList()
                .filter { !it.isDirectory && it.name.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
                .sortedBy {
                    Regex("slide(\\d+)\\.xml").find(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: 999
                }

            slideEntries.forEachIndexed { idx, entry ->
                sb.append("## 第 ").append(idx + 1).append(" 页\n")
                zip.getInputStream(entry).use { parseSlideXml(it, sb) }
                sb.append("\n")
            }
        }
        return sb.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun parseSlideXml(stream: InputStream, sb: StringBuilder) {
        parseSax(stream, object : DefaultHandler() {
            var inT = false
            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                if (stripNs(qName, localName) == "t") inT = true
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inT) sb.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                when (stripNs(qName, localName)) {
                    "t" -> inT = false
                    "p" -> sb.append('\n')
                }
            }
        })
    }

    // ---------- Legacy OLE2 (.doc/.xls/.ppt) best-effort ----------

    private fun extractLegacyBinaryText(file: File): String {
        val raw = file.readBytes()
        val utf16 = String(raw, Charsets.UTF_16LE)
        return Regex("[\\u4E00-\\u9FFF\\w\\s.,;:!?()（）【】《》%+-/]{6,}")
            .findAll(utf16)
            .map { it.value.trim() }
            .filter { it.length >= 6 && !it.startsWith("Root Entry") && !it.contains("WordDocument") }
            .distinct()
            .take(500)
            .joinToString("\n")
    }

    private fun parseSax(stream: InputStream, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        factory.newSAXParser().parse(stream, handler)
    }

    private fun stripNs(qName: String?, localName: String?): String {
        val raw = if (!qName.isNullOrEmpty()) qName else (localName ?: "")
        val idx = raw.indexOf(':')
        return if (idx >= 0) raw.substring(idx + 1) else raw
    }
}
