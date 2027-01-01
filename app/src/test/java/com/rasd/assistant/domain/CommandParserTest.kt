package com.rasd.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandParserTest {

    private val ahmed = Student("1", "أحمد محمد", aliases = listOf("أحمد"), seatNumber = 1)
    private val mohamed = Student("2", "محمد علي", aliases = listOf("محمد"), seatNumber = 2)
    private val fatma = Student("3", "فاطمة الزهراء", aliases = listOf("فاطمة"), seatNumber = 3)
    private val abdelrahman = Student("4", "عبدالرحمن سامي", aliases = listOf("عبدالرحمن"), seatNumber = 4)
    private val students = listOf(ahmed, mohamed, fatma, abdelrahman)

    private val ctx = ParserContext(students = students, currentWeek = 5)
    private val ctxNoWeek = ParserContext(students = students, currentWeek = null)

    private fun parse(text: String, context: ParserContext = ctx) =
        CommandParser.parse(text, context)

    private data class RecordCase(
        val text: String, val week: Int, val value: Double, val assumed: Boolean
    )

    @Test
    fun `تسجيل بصيغ متعددة`() {
        val cases = listOf(
            RecordCase("سجل أحمد الأسبوع 5 درجة 18", 5, 18.0, false),
            RecordCase("سجل أحمد الأسبوع خمسة درجة تمنتاشر", 5, 18.0, false),
            RecordCase("سجل أحمد محمد الأسبوع ٢ درجة ١٨٫٥", 2, 18.5, false),
            RecordCase("سجل فاطمة الأسبوع 7 درجة خمسة وعشرين ونص", 7, 25.5, false),
            RecordCase("سجل أحمد الأسبوع الخامس درجة 18", 5, 18.0, false),
            RecordCase("أحمد الأسبوع 5 تمنتاشر", 5, 18.0, false),
            RecordCase("سجل عبدالرحمن الأسبوع 3 درجة 30", 3, 30.0, false),
            RecordCase("سجل عبد الرحمن الأسبوع 3 درجة 30", 3, 30.0, false),
            RecordCase("سجل أحمد درجة 18", 5, 18.0, true),
            RecordCase("أحمد تمنتاشر", 5, 18.0, true),
            RecordCase("سجل أحمد الأسبوع 15 درجة أربعين", 15, 40.0, false),
            RecordCase("سجل أحمد الأسبوع 5 درجة نص", 5, 0.5, false)
        )
        for (case in cases) {
            val result = parse(case.text)
            assertTrue("${case.text} ← $result", result is ParseResult.Record)
            result as ParseResult.Record
            assertEquals(case.text, case.week, result.week)
            assertEquals(case.text, case.value, result.value, 1e-9)
            assertEquals(case.text, case.assumed, result.weekAssumed)
        }
    }

    @Test
    fun `الصفر بصيغه في التسجيل`() {
        for (text in listOf(
            "سجل أحمد الأسبوع 5 مفيش",
            "سجل أحمد الأسبوع 5 شرطة",
            "سجل أحمد الأسبوع 5 داش",
            "سجل أحمد الأسبوع 5 درجة صفر",
            "سجل أحمد الأسبوع 5 درجة زيرو"
        )) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.Record)
            assertEquals(text, 0.0, (result as ParseResult.Record).value, 1e-9)
        }
    }

    @Test
    fun `تسجيل غياب`() {
        for (text in listOf(
            "أحمد غايب الأسبوع 5",
            "سجل أحمد الأسبوع 5 غياب",
            "سجل غياب أحمد الأسبوع 5"
        )) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.RecordAbsence)
            assertEquals(text, 5, (result as ParseResult.RecordAbsence).week)
            assertEquals(text, false, result.weekAssumed)
        }
        val assumed = parse("أحمد غايب") as ParseResult.RecordAbsence
        assertEquals(5, assumed.week)
        assertTrue(assumed.weekAssumed)
    }

    @Test
    fun `استرجاع ومتوسط`() {
        for (text in listOf(
            "رجع درجة أحمد الأسبوع 5",
            "درجة أحمد الأسبوع 5 كام",
            "هات درجة أحمد الأسبوع 5"
        )) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.Retrieve)
            assertEquals(text, 5, (result as ParseResult.Retrieve).week)
            assertEquals(text, ahmed, result.student)
        }
        val noWeek = parse("درجة أحمد كام") as ParseResult.Retrieve
        assertNull(noWeek.week)

        for (text in listOf("متوسط أحمد", "متوسط أحمد كام", "أحمد متوسطه كام")) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.AverageQuery)
            assertEquals(text, ahmed, (result as ParseResult.AverageQuery).student)
        }
    }

    @Test
    fun `تعديل`() {
        val cases = listOf(
            "عدل درجة أحمد الأسبوع 5 لـ16",
            "عدل درجة أحمد الأسبوع 5 إلى ستاشر",
            "عدل درجة أحمد الأسبوع 5 من 18 لـ16",
            "غير درجة أحمد الأسبوع 5 لـ16"
        )
        for (text in cases) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.Edit)
            result as ParseResult.Edit
            assertEquals(text, Target.Specific(ahmed, ahmed.name, 5), result.target)
            assertEquals(text, EditValue.Score(16.0), result.newValue)
        }

        val toAbsence = parse("عدل درجة أحمد الأسبوع 5 خليها غياب") as ParseResult.Edit
        assertEquals(EditValue.Absence, toAbsence.newValue)
        assertEquals(Target.Specific(ahmed, ahmed.name, 5), toAbsence.target)

        val lastAbsence = parse("خليها غياب") as ParseResult.Edit
        assertEquals(Target.Last, lastAbsence.target)
        assertEquals(EditValue.Absence, lastAbsence.newValue)

        val lastScore = parse("خليها 16") as ParseResult.Edit
        assertEquals(Target.Last, lastScore.target)
        assertEquals(EditValue.Score(16.0), lastScore.newValue)

        val clearLast = parse("شيل الغياب") as ParseResult.Edit
        assertEquals(Target.Last, clearLast.target)
        assertEquals(EditValue.Cleared, clearLast.newValue)

        val clearSpecific = parse("شيل غياب أحمد الأسبوع 5") as ParseResult.Edit
        assertEquals(Target.Specific(ahmed, ahmed.name, 5), clearSpecific.target)
        assertEquals(EditValue.Cleared, clearSpecific.newValue)
    }

    @Test
    fun `مسح صريح فقط`() {
        for (text in listOf(
            "امسح درجة أحمد الأسبوع 5",
            "احذف درجة أحمد الأسبوع 5",
            "شيل درجة أحمد الأسبوع 5",
            "امسح درجة أحمد الأسبوع 5 مفيش" // مفيش هنا لا تحوّله لصفر
        )) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.Delete)
            assertEquals(
                text, Target.Specific(ahmed, ahmed.name, 5),
                (result as ParseResult.Delete).target
            )
        }
        for (text in listOf("امسح آخر درجة", "امسحها", "احذفها")) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.Delete)
            assertEquals(text, Target.Last, (result as ParseResult.Delete).target)
        }
    }

    @Test
    fun `تراجع وتأكيد ورفض وتصحيح`() {
        assertTrue(parse("تراجع") is ParseResult.Undo)
        assertTrue(parse("رجع آخر حاجة") is ParseResult.Undo)
        for (text in listOf("أيوه", "تمام", "احفظ", "تمام احفظ", "احفظ الدرجة")) {
            assertTrue(text, parse(text) is ParseResult.Confirm)
        }
        for (text in listOf("لأ", "إلغاء", "لأ إلغاء")) {
            assertTrue(text, parse(text) is ParseResult.Reject)
        }
        val correction = parse("لأ الدرجة تمنتاشر") as ParseResult.Correction
        assertEquals(EditValue.Score(18.0), correction.newValue)
        val correctionAbsence = parse("لأ الدرجة غياب") as ParseResult.Correction
        assertEquals(EditValue.Absence, correctionAbsence.newValue)
        assertTrue(parse("لأ الدرجة خمسة وأربعين") is ParseResult.InvalidGrade)
    }

    @Test
    fun `أسبوع ناقص في تعديل ومسح سؤال لا افتراض`() {
        val delete = parse("امسح درجة أحمد")
        assertTrue(delete is ParseResult.NeedWeek)
        assertEquals(ActionKind.DELETE, (delete as ParseResult.NeedWeek).action)

        val edit = parse("عدل درجة أحمد لـ16")
        assertTrue(edit is ParseResult.NeedWeek)
        assertEquals(ActionKind.EDIT, (edit as ParseResult.NeedWeek).action)

        val clear = parse("شيل غياب أحمد")
        assertTrue(clear is ParseResult.NeedWeek)

        // تسجيل بلا أسبوع وبلا أسبوع حالي = سؤال أيضًا
        val record = parse("سجل أحمد درجة 18", ctxNoWeek)
        assertTrue(record is ParseResult.NeedWeek)
        assertEquals(ActionKind.RECORD, (record as ParseResult.NeedWeek).action)
    }

    @Test
    fun `مسح جماعي محظور دائمًا`() {
        for (text in listOf(
            "امسح كل الدرجات",
            "امسح درجات أحمد",
            "امسح الطالب أحمد",
            "امسح درجات الفصل",
            "امسح جميع الدرجات",
            "امسح أحمد",
            "امسح الطلاب كلهم",
            "شيل كل حاجة",
            "احذف درجات فاطمة"
        )) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.MassDeleteBlocked)
        }
        // لكن درجة واحدة محددة بأسبوع ليست مسحًا جماعيًا
        assertTrue(parse("امسح درجة أحمد الأسبوع 5") is ParseResult.Delete)
    }

    @Test
    fun `أسابيع غير مسموحة ودرجات خارج النطاق`() {
        for ((text, week) in listOf(
            "سجل أحمد الأسبوع 6 درجة 18" to 6,
            "سجل أحمد الأسبوع 1 درجة 18" to 1,
            "سجل أحمد الأسبوع 12 درجة 18" to 12,
            "امسح درجة أحمد الأسبوع 16" to 16
        )) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.InvalidWeek)
            assertEquals(text, week, (result as ParseResult.InvalidWeek).week)
        }
        for (text in listOf(
            "سجل أحمد الأسبوع 5 درجة 45",
            "سجل أحمد الأسبوع 5 درجة خمسة وأربعين",
            "سجل أحمد الأسبوع 5 درجة 18.25",
            "سجل أحمد الأسبوع 5 درجة سالب خمسة",
            "عدل درجة أحمد الأسبوع 5 لـ41"
        )) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.InvalidGrade)
        }
        val step = parse("سجل أحمد الأسبوع 5 درجة 18.25") as ParseResult.InvalidGrade
        assertEquals(GradeInvalidReason.NOT_HALF_STEP, step.reason)
        val range = parse("سجل أحمد الأسبوع 5 درجة 45") as ParseResult.InvalidGrade
        assertEquals(GradeInvalidReason.OUT_OF_RANGE, range.reason)
    }

    @Test
    fun `نهاية عظمى مضبوطة للفصل`() {
        val small = ParserContext(students = students, currentWeek = 5, maxScore = 20.0)
        assertTrue(parse("سجل أحمد الأسبوع 5 درجة 20", small) is ParseResult.Record)
        assertTrue(parse("سجل أحمد الأسبوع 5 درجة 25", small) is ParseResult.InvalidGrade)
    }

    @Test
    fun `التباس وعدم وجود وتقريبي`() {
        val twoAhmeds = ParserContext(
            students = listOf(
                Student("1", "أحمد محمد", aliases = listOf("أحمد")),
                Student("2", "أحمد علي", aliases = listOf("أحمد"))
            ),
            currentWeek = 5
        )
        val ambiguous = parse("سجل أحمد الأسبوع 5 درجة 18", twoAhmeds)
        assertTrue(ambiguous is ParseResult.Ambiguous)
        assertEquals(2, (ambiguous as ParseResult.Ambiguous).candidates.size)

        // في العملية المدمرة الالتباس سؤال أيضًا، لا تنفيذ
        val ambiguousDelete = parse("امسح درجة أحمد الأسبوع 5", twoAhmeds)
        assertTrue(ambiguousDelete is ParseResult.Ambiguous)

        for (text in listOf("سجل زيد الأسبوع 5 درجة 18", "امسح درجة زيد الأسبوع 5")) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.NotFound)
            assertEquals(text, "زيد", (result as ParseResult.NotFound).rawName)
        }

        val fuzzy = parse("سجل احمذ الأسبوع 5 درجة 18") as ParseResult.Record
        assertEquals(ahmed, fuzzy.student)
        assertEquals(MatchKind.FUZZY, fuzzy.matchKind)
    }

    @Test
    fun `نواقص وأوامر مجهولة`() {
        assertTrue(parse("سجل أحمد الأسبوع 5") is ParseResult.NeedGrade)
        assertTrue(parse("عدل درجة أحمد الأسبوع 5") is ParseResult.NeedGrade)
        assertTrue(parse("سجل الأسبوع 5 درجة 18") is ParseResult.NeedStudent)
        assertTrue(parse("متوسط الفصل") is ParseResult.NeedStudent)
        assertTrue(parse("الجو حلو النهاردة") is ParseResult.Unknown)
        assertTrue(parse("") is ParseResult.Unknown)
    }

    @Test
    fun `بلا قائمة طلاب يعتمد الاسم النصي`() {
        val result = CommandParser.parse(
            "سجل خالد الأسبوع 5 درجة 18",
            ParserContext(currentWeek = 5)
        ) as ParseResult.Record
        assertNull(result.student)
        assertEquals("خالد", result.rawName)
        assertEquals(MatchKind.HEURISTIC, result.matchKind)
    }

    @Test
    fun `نوايا متعارضة لا تختلط`() {
        // «رجع درجة» استرجاع، و«رجع آخر حاجة» تراجع
        assertTrue(parse("رجع درجة أحمد الأسبوع 5") is ParseResult.Retrieve)
        assertTrue(parse("رجع آخر حاجة") is ParseResult.Undo)
        // «شيل الغياب» تعديل، و«شيل درجة» مسح
        assertTrue(parse("شيل الغياب") is ParseResult.Edit)
        assertTrue(parse("شيل درجة أحمد الأسبوع 5") is ParseResult.Delete)
        // صفر مسجل ليس غيابًا، والغياب ليس درجة صفر
        assertTrue(parse("سجل أحمد الأسبوع 5 درجة صفر") is ParseResult.Record)
        assertTrue(parse("سجل أحمد الأسبوع 5 غياب") is ParseResult.RecordAbsence)
    }
}
