package com.rasd.assistant.importer

import com.rasd.assistant.domain.Student
import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات استيراد CSV بملفات مولدة برمجيًا في الذاكرة.
 * لا حفظ ولا قاعدة بيانات: المعاينة فقط.
 */
class CsvImportTest {

    private fun parse(
        text: String,
        existing: List<Student> = emptyList(),
        options: ImportOptions = ImportOptions(),
        bom: Boolean = false,
        fileName: String = "كشف.csv"
    ): ImportPreview {
        val body = text.toByteArray(Charsets.UTF_8)
        val bytes = if (bom) {
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + body
        } else {
            body
        }
        return GradeImportParser.parse(bytes, fileName, existing, options)
    }

    private fun codes(row: ImportRow): List<ImportIssueCode> = row.issues.map { it.code }

    @Test
    fun `BOM وفاصلة منقوطة وأرقام هندية وفاصلة عشرية ومجموع كلي يُتجاهل`() {
        val preview = parse(
            """
            م;الاسم;أسبوع ١;أسبوع 2;المجموع;المتوسط (÷2)
            ١;أحمد محمد;٣٧;38,5;75,5;37,75
            2;سارة علي;غ;30;30;15
            """.trimIndent(),
            bom = true
        )
        assertEquals(ImportSourceFormat.CSV, preview.format)
        assertEquals(';', preview.delimiter)
        assertEquals("UTF-8", preview.encodingName)
        assertTrue(preview.isUsable)
        assertEquals(listOf(1, 2), preview.detectedWeeks)
        // المجموع الكلي والمتوسط عمودان متجاهلان لا أسبوع ثالث.
        assertEquals(ImportColumnKind.IGNORED, preview.columns[4].kind)
        assertEquals(ImportColumnKind.IGNORED, preview.columns[5].kind)

        val ahmed = preview.rows[0]
        assertEquals(1, ahmed.seatNumber)
        assertEquals("أحمد محمد", ahmed.name)
        assertEquals(37.0, ahmed.weekGrades(1)!!.total!!, 0.001)
        assertEquals(38.5, ahmed.weekGrades(2)!!.total!!, 0.001)
        assertTrue(ahmed.isReady)

        val sara = preview.rows[1]
        assertTrue(sara.weekGrades(1)!!.absent)
        assertNull(sara.weekGrades(1)!!.effectiveTotal)
        assertEquals(30.0, sara.weekGrades(2)!!.total!!, 0.001)
    }

    @Test
    fun `فاصلة واقتباس RFC4180 ودرجة عشرية مقتبسة`() {
        val preview = parse(
            "م,الاسم,أسبوع 1\n" +
                "1,\"أحمد محمد\",\"18,5\"\n" +
                "2,\"سارة \"\"نور\"\" علي\",20\n"
        )
        assertEquals(',', preview.delimiter)
        assertEquals(18.5, preview.rows[0].weekGrades(1)!!.total!!, 0.001)
        assertEquals("سارة \"نور\" علي", preview.rows[1].name)
    }

    @Test
    fun `tab وأرقام فارسية بفاصلة عشرية عربية`() {
        val preview = parse("م\tالاسم\tأسبوع 1\n۱\tأحمد\t۱۸٫۵\n")
        assertEquals('\t', preview.delimiter)
        assertEquals(1, preview.rows[0].seatNumber)
        assertEquals(18.5, preview.rows[0].weekGrades(1)!!.total!!, 0.001)
    }

    @Test
    fun `سجل رصد بصف أسبوع فوق خانات عشرين عشرة عشرة أربعين`() {
        val preview = parse(
            """
            ,,الأسبوع الأول,,,,الأسبوع الثاني,,,
            م,الاسم,تقييم,واجب,مواظبة,مجموع,تقييم,واجب,مواظبة,مجموع
            1,أحمد محمد,18,9,10,37,20,10,9,39
            2,سارة علي,15,,8,,غ,,,
            """.trimIndent()
        )
        assertTrue(preview.isUsable)
        assertEquals(1, preview.headerRowNumber)
        assertEquals(listOf(1, 2), preview.detectedWeeks)
        assertTrue(
            preview.fileIssues.any { it.code == ImportIssueCode.WEEK_FROM_TITLE_ROW }
        )
        val ahmed = preview.rows[0]
        assertEquals(18.0, ahmed.weekGrades(1)!!.assessment!!, 0.001)
        assertEquals(9.0, ahmed.weekGrades(1)!!.homework!!, 0.001)
        assertEquals(10.0, ahmed.weekGrades(1)!!.attendance!!, 0.001)
        assertEquals(37.0, ahmed.weekGrades(1)!!.effectiveTotal!!, 0.001)
        assertEquals(39.0, ahmed.weekGrades(2)!!.effectiveTotal!!, 0.001)
        assertFalse(ahmed.hasErrors)

        val sara = preview.rows[1]
        // خانة ناقصة: لا مجموع مخمّن.
        assertNull(sara.weekGrades(1)!!.componentSum)
        assertNull(sara.weekGrades(1)!!.effectiveTotal)
        assertTrue(sara.weekGrades(2)!!.absent)
    }

    @Test
    fun `خانات بلا رقم أسبوع تتسلسل من أسبوع البداية المختار`() {
        val preview = parse(
            """
            الاسم,تقييم,واجب,مواظبة,مجموع,تقييم,واجب,مواظبة,مجموع
            أحمد,18,9,10,37,19,10,10,39
            """.trimIndent(),
            options = ImportOptions(defaultWeek = 3)
        )
        assertEquals(listOf(3, 4), preview.detectedWeeks)
        assertEquals(37.0, preview.rows[0].weekGrades(3)!!.total!!, 0.001)
        assertEquals(39.0, preview.rows[0].weekGrades(4)!!.total!!, 0.001)
        assertTrue(
            preview.fileIssues.any {
                it.code == ImportIssueCode.WEEKS_INFERRED_SEQUENTIALLY
            }
        )
    }

    @Test
    fun `عناوين إنجليزية شائعة`() {
        val preview = parse(
            """
            Seat,Student Name,Week 1 Assessment,Week 1 Homework,Week 1 Attendance,Week 1 Total,Average
            1,Ahmed Mohamed,18,9,10,37,37
            """.trimIndent(),
            fileName = "grades.csv"
        )
        assertTrue(preview.isUsable)
        val row = preview.rows[0]
        assertEquals(1, row.seatNumber)
        assertEquals(18.0, row.weekGrades(1)!!.assessment!!, 0.001)
        assertEquals(37.0, row.weekGrades(1)!!.total!!, 0.001)
        assertEquals(ImportColumnKind.IGNORED, preview.columns[6].kind)
    }

    @Test
    fun `أخطاء عربية لكل صف بلا قص ولا إصلاح صامت`() {
        val preview = parse(
            """
            م,الاسم,تقييم أسبوع 1,واجب أسبوع 1,مواظبة أسبوع 1,مجموع أسبوع 1
            1,أحمد,25,9,10,44
            2,احمد,18,9,10,30
            2,سارة,18,9,10,37
            ,,18,9,10,37
            x,منى,ممتاز,9,10,37
            5,هبة,غ,,,
            """.trimIndent()
        )
        assertEquals(6, preview.rows.size)

        // تقييم 25 من 20 ومجموع 44 من 40: خطآن والقيم كما هي.
        val first = preview.rows[0]
        assertEquals(
            listOf(
                ImportIssueCode.GRADE_OUT_OF_RANGE,
                ImportIssueCode.GRADE_OUT_OF_RANGE
            ),
            codes(first)
        )
        assertEquals(25.0, first.weekGrades(1)!!.assessment!!, 0.001)
        assertFalse(first.isReady)

        // تكرار بعد التطبيع + مجموع لا يساوي الخانات.
        val second = preview.rows[1]
        assertTrue(ImportIssueCode.DUPLICATE_NAME in codes(second))
        assertTrue(ImportIssueCode.TOTAL_MISMATCH in codes(second))

        assertTrue(ImportIssueCode.DUPLICATE_SEAT in codes(preview.rows[2]))
        assertTrue(ImportIssueCode.MISSING_NAME in codes(preview.rows[3]))

        val mona = preview.rows[4]
        assertTrue(ImportIssueCode.SEAT_NOT_NUMBER in codes(mona))
        assertTrue(ImportIssueCode.GRADE_NOT_NUMBER in codes(mona))
        assertNull(mona.seatNumber)

        val heba = preview.rows[5]
        assertTrue(heba.weekGrades(1)!!.absent)
        assertTrue(heba.isReady)

        // كل الرسائل عربية جاهزة للعرض.
        assertTrue(
            preview.rows.flatMap { it.issues }.all { issue ->
                issue.messageAr.any { it in '\u0600'..'\u06FF' }
            }
        )
    }

    @Test
    fun `مطابقة تامة ومطبعة وغامضة وجديدة بلا تخمين`() {
        val existing = listOf(
            Student(id = "1", name = "أحمد محمد", seatNumber = 1),
            Student(id = "2", name = "فاطمة علي", seatNumber = 2),
            Student(id = "3", name = "محمد أحمد", seatNumber = 3),
            Student(id = "4", name = "محمد احمد", seatNumber = 4)
        )
        val preview = parse(
            """
            م,الاسم,أسبوع 1
            9,أحمد محمد,37
            2,فاطمه علي,36
            3,محمّد أحمد,35
            5,خالد سمير,34
            6,أحمد,33
            """.trimIndent(),
            existing = existing
        )
        val rows = preview.rows
        assertTrue(rows[0].match is NameImportMatch.Exact)
        // رقم الجلوس مختلف عن المسجل: تحذير لا منع.
        assertTrue(ImportIssueCode.SEAT_DIFFERS_FROM_EXISTING in codes(rows[0]))
        assertTrue(rows[0].isReady)

        val normalized = rows[1].match
        assertTrue(normalized is NameImportMatch.Normalized)
        assertEquals("2", (normalized as NameImportMatch.Normalized).studentId)

        // يطابق طالبين بعد التطبيع: غامض للمراجعة، لا اختيار تلقائي.
        val ambiguous = rows[2].match
        assertTrue(ambiguous is NameImportMatch.Ambiguous)
        assertEquals(
            setOf("3", "4"),
            (ambiguous as NameImportMatch.Ambiguous).candidates.map { it.studentId }.toSet()
        )
        assertTrue(rows[2].needsReview)
        assertFalse(rows[2].isReady)
        assertTrue(ImportIssueCode.AMBIGUOUS_MATCH in codes(rows[2]))

        assertTrue(rows[3].match is NameImportMatch.NewStudent)
        // الاسم الأول وحده لا يطابق: لا تخمين.
        assertTrue(rows[4].match is NameImportMatch.NewStudent)

        assertEquals(2, preview.matchedCount)
        assertEquals(2, preview.newStudentCount)
        assertEquals(1, preview.reviewRows.size)
    }

    @Test
    fun `بلا صف عناوين أسماء فقط أو رقم واسم وما عداه خطأ صريح`() {
        val namesOnly = parse("أحمد محمد\nسارة علي\n")
        assertTrue(namesOnly.isUsable)
        assertNull(namesOnly.headerRowNumber)
        assertEquals(2, namesOnly.rows.size)
        assertTrue(namesOnly.rows.all { it.weeks.isEmpty() })
        assertTrue(
            namesOnly.fileIssues.any { it.code == ImportIssueCode.NO_HEADER_ROW }
        )

        val seatAndName = parse("1,أحمد محمد\n2,سارة علي\n")
        assertEquals(1, seatAndName.rows[0].seatNumber)
        assertEquals("سارة علي", seatAndName.rows[1].name)

        val gradesNoHeader = parse("أحمد,18,19\nسارة,20,17\n")
        assertFalse(gradesNoHeader.isUsable)
        assertTrue(gradesNoHeader.rows.isEmpty())
        assertTrue(
            gradesNoHeader.fileIssues.any { it.code == ImportIssueCode.NO_NAME_COLUMN }
        )
    }

    @Test
    fun `صفوف عنوانية فوق الكشف وتوقيع وتذييل تحتها تُتخطى`() {
        val preview = parse(
            """
            مدرسة النور الابتدائية
            اللغة العربية,فصل 1/3
            م,الاسم,أسبوع 1
            1,أحمد محمد,18
            2,سارة علي,19
            المجموع,,37
            معلم المادة: أستاذ محمد
            """.trimIndent()
        )
        assertEquals(3, preview.headerRowNumber)
        assertEquals(listOf("أحمد محمد", "سارة علي"), preview.rows.map { it.name })
        assertEquals(listOf(4, 5), preview.rows.map { it.sourceRowNumber })
        assertTrue(preview.skippedRowCount >= 2)
        assertTrue(
            preview.fileIssues.any { it.code == ImportIssueCode.ROWS_SKIPPED }
        )
    }

    @Test
    fun `ترميز windows-1256 العربي من إكسل ويندوز`() {
        val text = "م,الاسم,أسبوع 1\n1,أحمد محمد,18\n"
        val bytes = text.toByteArray(Charset.forName("windows-1256"))
        val preview = GradeImportParser.parse(bytes, "كشف.csv")
        assertEquals("windows-1256", preview.encodingName)
        assertEquals("أحمد محمد", preview.rows[0].name)
        assertEquals(18.0, preview.rows[0].weekGrades(1)!!.total!!, 0.001)
    }

    @Test
    fun `ملف فارغ وXLS قديم وصيغة غير مدعومة أخطاء عربية بلا استثناء`() {
        val empty = GradeImportParser.parse(ByteArray(0), "كشف.csv")
        assertFalse(empty.isUsable)
        assertEquals(ImportIssueCode.EMPTY_FILE, empty.fileIssues[0].code)

        val xlsMagic = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(), 0, 0, 0, 0
        )
        val xls = GradeImportParser.parse(xlsMagic, "كشف.xls")
        assertFalse(xls.isUsable)
        assertEquals(ImportIssueCode.UNSUPPORTED_FORMAT, xls.fileIssues[0].code)
        assertTrue(xls.fileIssues[0].messageAr.contains("XLSX"))

        val pdf = GradeImportParser.parse("%PDF-1.7".toByteArray(), "كشف.pdf")
        assertEquals(ImportIssueCode.UNSUPPORTED_FORMAT, pdf.fileIssues[0].code)
    }

    @Test
    fun `عمود مجهول ومكرر يُتجاهلان بتحذير وباقي الكشف يعمل`() {
        val preview = parse(
            """
            م,الاسم,أسبوع 1,أسبوع 1,عمود غريب
            1,أحمد,18,19,xyz
            """.trimIndent()
        )
        assertTrue(preview.isUsable)
        assertEquals(18.0, preview.rows[0].weekGrades(1)!!.total!!, 0.001)
        assertEquals(ImportColumnKind.IGNORED, preview.columns[3].kind)
        assertEquals(ImportColumnKind.IGNORED, preview.columns[4].kind)
        assertTrue(
            preview.fileIssues.count { it.code == ImportIssueCode.COLUMN_IGNORED } >= 2
        )
    }
}
