package com.rasd.assistant.importer

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات قارئ XLSX بلا مكتبة: مصنفات صغيرة تُبنى برمجيًا هنا
 * (ZIP + XML) كما ينتجها Excel، بلا ملفات ثنائية في المستودع.
 */
class XlsxImportTest {

    // ---------- بناء XLSX برمجيًا ----------

    private fun escapeXml(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun inlineCell(ref: String, text: String): String =
        "<c r=\"$ref\" t=\"inlineStr\"><is><t>${escapeXml(text)}</t></is></c>"

    private fun sharedCell(ref: String, index: Int): String =
        "<c r=\"$ref\" t=\"s\"><v>$index</v></c>"

    private fun numberCell(ref: String, value: String): String =
        "<c r=\"$ref\"><v>$value</v></c>"

    private fun sheetXml(rows: String, extra: String = ""): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
        <sheetData>$rows</sheetData>$extra</worksheet>"""

    /**
     * مصنف من أوراق (اسم ← XML الورقة) وسلاسل مشتركة اختيارية
     * بصيغة XML خام لكل سلسلة، لاختبار النص الغني والكيانات.
     */
    private fun buildXlsx(
        sheets: List<Pair<String, String>>,
        sharedStringsXml: List<String>? = null
    ): ByteArray {
        val workbookSheets = sheets.mapIndexed { index, (name, _) ->
            "<sheet name=\"${escapeXml(name)}\" sheetId=\"${index + 1}\" r:id=\"rId${index + 1}\"/>"
        }.joinToString("")
        val workbook = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
            <sheets>$workbookSheets</sheets></workbook>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            sheets.mapIndexed { index, _ ->
                "<Relationship Id=\"rId${index + 1}\" " +
                    "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" " +
                    "Target=\"worksheets/sheet${index + 1}.xml\"/>"
            }.joinToString("") + "</Relationships>"

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun entry(path: String, content: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry("xl/workbook.xml", workbook)
            entry("xl/_rels/workbook.xml.rels", rels)
            if (sharedStringsXml != null) {
                val sst = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                        count="${sharedStringsXml.size}" uniqueCount="${sharedStringsXml.size}">""" +
                    sharedStringsXml.joinToString("") { "<si>$it</si>" } + "</sst>"
                entry("xl/sharedStrings.xml", sst)
            }
            sheets.forEachIndexed { index, (_, xml) ->
                entry("xl/worksheets/sheet${index + 1}.xml", xml)
            }
        }
        return out.toByteArray()
    }

    private fun simpleShared(vararg texts: String): List<String> =
        texts.map { "<t>${escapeXml(it)}</t>" }

    // ---------- الاختبارات ----------

    @Test
    fun `sharedStrings وأرقام وinlineStr وخلايا متفرقة وصيغة بقيمة مخزنة`() {
        val shared = simpleShared("م", "الاسم", "أسبوع 1", "أسبوع 2") +
            listOf("<t>أحمد &amp; محمد</t>") +
            simpleShared("سارة علي")
        val sheet = sheetXml(
            """
            <row r="1">${sharedCell("A1", 0)}${sharedCell("B1", 1)}${sharedCell("C1", 2)}${sharedCell("D1", 3)}</row>
            <row r="2">${numberCell("A2", "1")}${sharedCell("B2", 4)}${numberCell("C2", "37.5")}
                <c r="D2"><f>C2+0.5</f><v>38</v></c></row>
            <row r="3">${numberCell("A3", "2")}${inlineCell("B3", "منى خالد")}${numberCell("D3", "30")}</row>
            <row r="4">${numberCell("A4", "3")}${sharedCell("B4", 5)}${inlineCell("C4", "غ")}</row>
            """.trimIndent()
        )
        val preview = GradeImportParser.parse(
            buildXlsx(listOf("كشف الفصل" to sheet), shared), "كشف.xlsx"
        )
        assertEquals(ImportSourceFormat.XLSX, preview.format)
        assertEquals("كشف الفصل", preview.sheetName)
        assertEquals(listOf("كشف الفصل"), preview.sheetNames)
        assertNull(preview.delimiter)
        assertTrue(preview.isUsable)
        assertEquals(3, preview.rows.size)

        // كيان &amp; فُكّ، والصيغة أُخذت قيمتها المخزنة.
        assertEquals("أحمد & محمد", preview.rows[0].name)
        assertEquals(37.5, preview.rows[0].weekGrades(1)!!.total!!, 0.001)
        assertEquals(38.0, preview.rows[0].weekGrades(2)!!.total!!, 0.001)

        // خلية أسبوع 1 غائبة من الصف المتفرق: فارغة لا مزاحة.
        assertNull(preview.rows[1].weekGrades(1)!!.total)
        assertEquals(30.0, preview.rows[1].weekGrades(2)!!.total!!, 0.001)
        assertEquals(3, preview.rows[1].sourceRowNumber)

        assertTrue(preview.rows[2].weekGrades(1)!!.absent)
    }

    @Test
    fun `نص غني متعدد المقاطع مع استبعاد النطق الصوتي`() {
        val shared = simpleShared("الاسم", "أسبوع 1") + listOf(
            "<r><t>أحمد </t></r><r><t>محمد</t></r>" +
                "<rPh sb=\"0\" eb=\"1\"><t>phonetic</t></rPh>"
        )
        val sheet = sheetXml(
            """
            <row r="1">${sharedCell("A1", 0)}${sharedCell("B1", 1)}</row>
            <row r="2">${sharedCell("A2", 2)}${numberCell("B2", "35")}</row>
            """.trimIndent()
        )
        val preview = GradeImportParser.parse(
            buildXlsx(listOf("Sheet1" to sheet), shared), "grades.xlsx"
        )
        assertEquals("أحمد محمد", preview.rows[0].name)
        assertEquals(35.0, preview.rows[0].weekGrades(1)!!.total!!, 0.001)
    }

    @Test
    fun `سجل رصد بخانات مدمجة العنوان فوق كل أسبوع`() {
        val headers = listOf(
            "م", "الاسم",
            "تقييم", "واجب", "مواظبة", "مجموع",
            "تقييم", "واجب", "مواظبة", "مجموع"
        )
        val columns = listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J")
        val headerRow = headers.mapIndexed { index, header ->
            inlineCell("${columns[index]}2", header)
        }.joinToString("")
        val sheet = sheetXml(
            """
            <row r="1">${inlineCell("C1", "الأسبوع الأول")}${inlineCell("G1", "الأسبوع الثاني")}</row>
            <row r="2">$headerRow</row>
            <row r="3">${numberCell("A3", "1")}${inlineCell("B3", "أحمد محمد")}
                ${numberCell("C3", "18")}${numberCell("D3", "9")}${numberCell("E3", "10")}
                ${numberCell("F3", "37")}${numberCell("G3", "20")}${numberCell("H3", "10")}
                ${numberCell("I3", "9")}${numberCell("J3", "39")}</row>
            """.trimIndent(),
            extra = "<mergeCells count=\"2\">" +
                "<mergeCell ref=\"C1:F1\"/><mergeCell ref=\"G1:J1\"/></mergeCells>"
        )
        val preview = GradeImportParser.parse(
            buildXlsx(listOf("سجل الرصد" to sheet)), "سجل.xlsx"
        )
        assertTrue(preview.isUsable)
        assertEquals(listOf(1, 2), preview.detectedWeeks)
        val row = preview.rows[0]
        assertEquals(18.0, row.weekGrades(1)!!.assessment!!, 0.001)
        assertEquals(37.0, row.weekGrades(1)!!.total!!, 0.001)
        assertEquals(20.0, row.weekGrades(2)!!.assessment!!, 0.001)
        assertEquals(39.0, row.weekGrades(2)!!.total!!, 0.001)
        assertFalse(row.hasErrors)
    }

    @Test
    fun `اختيار ورقة بالاسم وورقة غير موجودة خطأ يعدد المتاح`() {
        fun classSheet(student: String, grade: String): String = sheetXml(
            """
            <row r="1">${inlineCell("A1", "م")}${inlineCell("B1", "الاسم")}${inlineCell("C1", "أسبوع 1")}</row>
            <row r="2">${numberCell("A2", "1")}${inlineCell("B2", student)}${numberCell("C2", grade)}</row>
            """.trimIndent()
        )
        val bytes = buildXlsx(
            listOf(
                "الفصل الأول" to classSheet("أحمد", "30"),
                "الفصل الثاني" to classSheet("سارة", "35")
            )
        )
        val first = GradeImportParser.parse(bytes, "فصول.xlsx")
        assertEquals("الفصل الأول", first.sheetName)
        assertEquals(listOf("الفصل الأول", "الفصل الثاني"), first.sheetNames)
        assertEquals("أحمد", first.rows[0].name)

        val second = GradeImportParser.parse(
            bytes, "فصول.xlsx",
            options = ImportOptions(sheetName = "الفصل الثاني")
        )
        assertEquals("سارة", second.rows[0].name)
        assertEquals(35.0, second.rows[0].weekGrades(1)!!.total!!, 0.001)

        val missing = GradeImportParser.parse(
            bytes, "فصول.xlsx",
            options = ImportOptions(sheetName = "الفصل الثالث")
        )
        assertFalse(missing.isUsable)
        assertEquals(ImportIssueCode.SHEET_NOT_FOUND, missing.fileIssues[0].code)
        assertTrue(missing.fileIssues[0].messageAr.contains("الفصل الأول"))
    }

    @Test
    fun `صيغة بلا قيمة محسوبة تحذير وخلية فارغة لا صفر مخمّن`() {
        val sheet = sheetXml(
            """
            <row r="1">${inlineCell("A1", "الاسم")}${inlineCell("B1", "أسبوع 1")}</row>
            <row r="2">${inlineCell("A2", "أحمد")}<c r="B2"><f>SUM(C2:D2)</f></c></row>
            """.trimIndent()
        )
        val preview = GradeImportParser.parse(
            buildXlsx(listOf("Sheet1" to sheet)), "grades.xlsx"
        )
        assertTrue(preview.isUsable)
        assertNull(preview.rows[0].weekGrades(1)!!.total)
        assertTrue(
            preview.fileIssues.any {
                it.code == ImportIssueCode.FORMULA_WITHOUT_CACHED_VALUE
            }
        )
    }

    @Test
    fun `حزمة تالفة أو بلا أوراق خطأ عربي بلا استثناء`() {
        val garbage = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4) +
            "not a zip at all".toByteArray()
        val corrupt = GradeImportParser.parse(garbage, "كشف.xlsx")
        assertFalse(corrupt.isUsable)
        assertEquals(ImportIssueCode.CORRUPT_FILE, corrupt.fileIssues[0].code)

        val emptyZip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("docProps/core.xml"))
                zip.write("<core/>".toByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        val noSheets = GradeImportParser.parse(emptyZip, "كشف.xlsx")
        assertFalse(noSheets.isUsable)
        assertEquals(ImportIssueCode.CORRUPT_FILE, noSheets.fileIssues[0].code)

        // XML ورقة مكسور البنية.
        val brokenSheet = buildXlsx(
            listOf("Sheet1" to "<worksheet><sheetData><row></worksheet>")
        )
        val broken = GradeImportParser.parse(brokenSheet, "كشف.xlsx")
        assertFalse(broken.isUsable)
        assertEquals(ImportIssueCode.CORRUPT_FILE, broken.fileIssues[0].code)
    }

    @Test
    fun `أخطاء الدرجات والمطابقة تعمل في XLSX كما في CSV`() {
        val sheet = sheetXml(
            """
            <row r="1">${inlineCell("A1", "م")}${inlineCell("B1", "الاسم")}
                ${inlineCell("C1", "تقييم أسبوع 1")}${inlineCell("D1", "مجموع أسبوع 1")}</row>
            <row r="2">${numberCell("A2", "1")}${inlineCell("B2", "أحمد محمد")}
                ${numberCell("C2", "25")}${numberCell("D2", "37")}</row>
            <row r="3">${numberCell("A3", "2")}${inlineCell("B3", "سارة علي")}
                ${inlineCell("C3", "غ")}${inlineCell("D3", "غ")}</row>
            """.trimIndent()
        )
        val preview = GradeImportParser.parse(
            buildXlsx(listOf("Sheet1" to sheet)), "grades.xlsx",
            existingStudents = listOf(
                com.rasd.assistant.domain.Student("s1", "احمد محمد", seatNumber = 1)
            )
        )
        val ahmed = preview.rows[0]
        assertTrue(ahmed.match is NameImportMatch.Normalized)
        assertTrue(
            ahmed.issues.any { it.code == ImportIssueCode.GRADE_OUT_OF_RANGE }
        )
        assertFalse(ahmed.isReady)
        assertTrue(preview.rows[1].weekGrades(1)!!.absent)
        assertTrue(preview.rows[1].isReady)
    }
}
