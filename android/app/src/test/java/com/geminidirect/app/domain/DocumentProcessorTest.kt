package com.geminidirect.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentProcessorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun createZip(name: String, entries: Map<String, String>): File {
        val f = tmp.newFile(name)
        ZipOutputStream(f.outputStream()).use { zos ->
            entries.forEach { (path, content) ->
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return f
    }

    @Test
    fun parsesDocxParagraphsAndTables() {
        val docx = createZip(
            "report.docx",
            mapOf(
                "word/document.xml" to """
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body>
                        <w:p><w:r><w:t>项目总结报告</w:t></w:r></w:p>
                        <w:tbl>
                          <w:tr>
                            <w:tc><w:p><w:r><w:t>指标</w:t></w:r></w:p></w:tc>
                            <w:tc><w:p><w:r><w:t>数值</w:t></w:r></w:p></w:tc>
                          </w:tr>
                        </w:tbl>
                      </w:body>
                    </w:document>
                """.trimIndent()
            )
        )
        val outDir = tmp.newFolder("out_docx")
        val prepared = DocumentProcessor.prepareForGemini(docx, "report.docx", null, outDir)
        assertEquals("text/plain", prepared.mimeType)
        assertEquals("doc", prepared.attachmentType)
        val text = prepared.uploadFile.readText(Charsets.UTF_8)
        assertTrue(text.contains("项目总结报告"))
        assertTrue(text.contains("指标"))
        assertTrue(text.contains("数值"))
    }

    @Test
    fun parsesXlsxSharedStringsAndNumbers() {
        val xlsx = createZip(
            "sales.xlsx",
            mapOf(
                "xl/workbook.xml" to """
                    <workbook><sheets><sheet name="季度营收" sheetId="1"/></sheets></workbook>
                """.trimIndent(),
                "xl/sharedStrings.xml" to """
                    <sst><si><t>产品</t></si><si><t>收入</t></si><si><t>Gemini会员</t></si></sst>
                """.trimIndent(),
                "xl/worksheets/sheet1.xml" to """
                    <worksheet><sheetData>
                      <row r="1"><c t="s"><v>0</v></c><c t="s"><v>1</v></c></row>
                      <row r="2"><c t="s"><v>2</v></c><c><v>98500</v></c></row>
                    </sheetData></worksheet>
                """.trimIndent()
            )
        )
        val outDir = tmp.newFolder("out_xlsx")
        val prepared = DocumentProcessor.prepareForGemini(xlsx, "sales.xlsx", null, outDir)
        assertEquals("text/plain", prepared.mimeType)
        assertEquals("sheet", prepared.attachmentType)
        val text = prepared.uploadFile.readText(Charsets.UTF_8)
        assertTrue(text.contains("季度营收"))
        assertTrue(text.contains("Gemini会员"))
        assertTrue(text.contains("98500"))
    }

    @Test
    fun parsesPptxMultipleSlidesInOrder() {
        val pptx = createZip(
            "deck.pptx",
            mapOf(
                "ppt/slides/slide2.xml" to "<p:sld xmlns:p=\"http://p\" xmlns:a=\"http://a\"><a:p><a:t>第二页结论</a:t></a:p></p:sld>",
                "ppt/slides/slide1.xml" to "<p:sld xmlns:p=\"http://p\" xmlns:a=\"http://a\"><a:p><a:t>第一页标题</a:t></a:p></p:sld>"
            )
        )
        val outDir = tmp.newFolder("out_pptx")
        val prepared = DocumentProcessor.prepareForGemini(pptx, "deck.pptx", null, outDir)
        assertEquals("text/plain", prepared.mimeType)
        assertEquals("slide", prepared.attachmentType)
        val text = prepared.uploadFile.readText(Charsets.UTF_8)
        assertTrue(text.indexOf("第一页标题") in 0 until text.indexOf("第二页结论"))
    }

    @Test
    fun normalizesCsvAndCodeMimeTypes() {
        val csv = tmp.newFile("data.csv").apply { writeText("a,b\n1,2") }
        val py = tmp.newFile("script.py").apply { writeText("print('hi')") }
        val outDir = tmp.newFolder("out_txt")

        val pCsv = DocumentProcessor.prepareForGemini(csv, "data.csv", "application/octet-stream", outDir)
        assertEquals("text/csv", pCsv.mimeType)

        val pPy = DocumentProcessor.prepareForGemini(py, "script.py", "application/octet-stream", outDir)
        assertEquals("text/plain", pPy.mimeType)
    }
}
