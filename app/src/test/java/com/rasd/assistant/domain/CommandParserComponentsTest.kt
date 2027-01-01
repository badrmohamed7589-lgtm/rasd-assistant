package com.rasd.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** أوامر الخانات الثلاث صوتًا وكيبوردًا (نفس المحلل): منفصلة ومجمعة. */
class CommandParserComponentsTest {

    private val ahmed = Student("1", "أحمد محمد", aliases = listOf("أحمد"), seatNumber = 1)
    private val students = listOf(ahmed)
    private val ctx = ParserContext(students = students, currentWeek = 5)
    private val ctxNoWeek = ParserContext(students = students, currentWeek = null)

    private fun parse(text: String, context: ParserContext = ctx) =
        CommandParser.parse(text, context)

    @Test
    fun `رصد الخانات مجمعة بمجموع تلقائي`() {
        for (text in listOf(
            "أحمد أسبوع 5 تقييم 15 واجب 10 مواظبة 10",
            "سجل أحمد الأسبوع 5 تقييم 15 واجب 10 مواظبة 10",
            "سجل أحمد الأسبوع الخامس التقييم الأسبوعي 15 كراس الواجب 10 مواظبة وسلوك 10",
            "أحمد الأسبوع 5 تقييم خمستاشر واجب عشرة ومواظبة عشرة"
        )) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.Record)
            result as ParseResult.Record
            assertEquals(text, ahmed, result.student)
            assertEquals(text, 5, result.week)
            assertEquals(text, 35.0, result.value, 1e-9)
            assertEquals(
                text,
                ComponentScores(assessment = 15.0, homework = 10.0, attendance = 10.0),
                result.components
            )
        }
    }

    @Test
    fun `رصد خانة واحدة منفصلة وأسبوع حالي مفترض`() {
        val homework = parse("سجل أحمد الأسبوع 5 واجب 8") as ParseResult.Record
        assertEquals(8.0, homework.value, 1e-9)
        assertEquals(ComponentScores(homework = 8.0), homework.components)

        val assumed = parse("أحمد تقييم 15") as ParseResult.Record
        assertEquals(5, assumed.week)
        assertTrue(assumed.weekAssumed)
        assertEquals(ComponentScores(assessment = 15.0), assumed.components)

        // قيمة الخانة بعيدة عن اسمها
        val distant = parse("سجل واجب أحمد الأسبوع 5 تمانية ونص") as ParseResult.Record
        assertEquals(ComponentScores(homework = 8.5), distant.components)

        // مفيش في خانة = صفر مرصود لا غياب
        val zero = parse("أحمد الأسبوع 5 مواظبة مفيش") as ParseResult.Record
        assertEquals(ComponentScores(attendance = 0.0), zero.components)

        // خانتان فقط: الثالثة لا تُمسّ عند التنفيذ (دمج)
        val two = parse("أحمد الأسبوع 5 تقييم 15 واجب 10") as ParseResult.Record
        assertEquals(25.0, two.value, 1e-9)
        assertNull(two.components!!.attendance)
    }

    @Test
    fun `رصد مجموع صريح بلا خانات يبقى كما كان`() {
        for (text in listOf(
            "سجل أحمد الأسبوع 5 درجة 35",
            "سجل أحمد الأسبوع 5 مجموع 35",
            "أحمد الأسبوع 5 خمسة وتلاتين"
        )) {
            val result = parse(text) as ParseResult.Record
            assertEquals(text, 35.0, result.value, 1e-9)
            assertNull(text, result.components)
        }
    }

    @Test
    fun `حد كل خانة وخطوة النصف يرفضان بلا قص`() {
        val cases = listOf(
            Triple("أحمد الأسبوع 5 تقييم 25", 25.0, GradeComponent.ASSESSMENT),
            Triple("أحمد الأسبوع 5 واجب 11", 11.0, GradeComponent.HOMEWORK),
            Triple("أحمد الأسبوع 5 مواظبة 15", 15.0, GradeComponent.ATTENDANCE),
            Triple(
                "أحمد الأسبوع 5 تقييم 15 واجب 10 مواظبة 10.5",
                10.5, GradeComponent.ATTENDANCE
            )
        )
        for ((text, value, component) in cases) {
            val result = parse(text)
            assertTrue("$text ← $result", result is ParseResult.InvalidGrade)
            result as ParseResult.InvalidGrade
            assertEquals(text, value, result.value, 1e-9)
            assertEquals(text, component, result.component)
            assertEquals(text, GradeInvalidReason.OUT_OF_RANGE, result.reason)
        }
        val step = parse("أحمد الأسبوع 5 واجب 8.25") as ParseResult.InvalidGrade
        assertEquals(GradeComponent.HOMEWORK, step.component)
        assertEquals(GradeInvalidReason.NOT_HALF_STEP, step.reason)

        // الحدود نفسها صالحة
        assertTrue(parse("أحمد الأسبوع 5 تقييم 20 واجب 10 مواظبة 10") is ParseResult.Record)
    }

    @Test
    fun `تعديل خانة بعينها وعدة خانات وآخر عملية`() {
        val single = parse("عدل واجب أحمد الأسبوع 5 لـ8") as ParseResult.Edit
        assertEquals(Target.Specific(ahmed, ahmed.name, 5), single.target)
        assertEquals(EditValue.Score(8.0, GradeComponent.HOMEWORK), single.newValue)
        assertEquals(GradeComponent.HOMEWORK, single.component)
        assertNull(single.components)

        val distant = parse("عدل واجب أحمد الأسبوع 5 من 10 لـ8") as ParseResult.Edit
        assertEquals(EditValue.Score(8.0, GradeComponent.HOMEWORK), distant.newValue)

        val multi = parse(
            "عدل أحمد الأسبوع 5 تقييم 15 واجب 10 مواظبة 10"
        ) as ParseResult.Edit
        assertEquals(EditValue.Score(35.0), multi.newValue)
        assertEquals(
            ComponentScores(assessment = 15.0, homework = 10.0, attendance = 10.0),
            multi.components
        )

        val last = parse("خليها واجب 8") as ParseResult.Edit
        assertEquals(Target.Last, last.target)
        assertEquals(EditValue.Score(8.0, GradeComponent.HOMEWORK), last.newValue)

        // تعديل مجموع كما كان
        val total = parse("عدل درجة أحمد الأسبوع 5 لـ16") as ParseResult.Edit
        assertEquals(EditValue.Score(16.0), total.newValue)
        assertNull(total.component)
        assertNull(total.components)
    }

    @Test
    fun `مسح خانة بعينها ومسح الأسبوع كله وحظر الجماعي`() {
        val component = parse("امسح واجب أحمد الأسبوع 5") as ParseResult.Delete
        assertEquals(Target.Specific(ahmed, ahmed.name, 5), component.target)
        assertEquals(GradeComponent.HOMEWORK, component.component)

        val withGradeWord = parse("امسح درجة الواجب أحمد الأسبوع 5") as ParseResult.Delete
        assertEquals(GradeComponent.HOMEWORK, withGradeWord.component)

        val whole = parse("امسح درجة أحمد الأسبوع 5") as ParseResult.Delete
        assertNull(whole.component)

        val last = parse("امسح آخر واجب") as ParseResult.Delete
        assertEquals(Target.Last, last.target)
        assertEquals(GradeComponent.HOMEWORK, last.component)

        // خانة محددة بلا أسبوع: سؤال لا حظر جماعي
        val needWeek = parse("امسح واجب أحمد")
        assertTrue(needWeek is ParseResult.NeedWeek)
        assertEquals(ActionKind.DELETE, (needWeek as ParseResult.NeedWeek).action)

        // الجماعي محظور حتى مع خانة، ومسح عدة خانات بأمر واحد مرفوض
        for (text in listOf(
            "امسح كل الواجب",
            "امسح واجب الطلاب",
            "امسح واجب ومواظبة أحمد الأسبوع 5"
        )) {
            val result = parse(text)
            assertTrue(
                "$text ← $result",
                result is ParseResult.MassDeleteBlocked || result is ParseResult.Unknown
            )
        }
    }

    @Test
    fun `غياب وتراجع واسترجاع خانة كما هي`() {
        assertTrue(parse("أحمد غايب الأسبوع 5") is ParseResult.RecordAbsence)
        assertTrue(parse("تراجع") is ParseResult.Undo)
        assertTrue(parse("رجع آخر حاجة") is ParseResult.Undo)

        val retrieve = parse("واجب أحمد الأسبوع 5 كام") as ParseResult.Retrieve
        assertEquals(ahmed, retrieve.student)
        assertEquals(5, retrieve.week)
        assertEquals(GradeComponent.HOMEWORK, retrieve.component)

        val whole = parse("هات درجة أحمد الأسبوع 5") as ParseResult.Retrieve
        assertNull(whole.component)

        // غياب مع خانة التباس يُرفض، والغياب للأسبوع كله فقط
        assertTrue(parse("سجل أحمد الأسبوع 5 مواظبة غياب") is ParseResult.Unknown)
        assertTrue(parse("متوسط واجب أحمد") is ParseResult.Unknown)
    }

    @Test
    fun `تصحيح أثناء التأكيد بخانة وبخانات`() {
        val single = parse("لأ الواجب تمانية") as ParseResult.Correction
        assertEquals(EditValue.Score(8.0, GradeComponent.HOMEWORK), single.newValue)
        assertEquals(GradeComponent.HOMEWORK, single.component)

        val multi = parse("لأ تقييم 15 واجب 10 مواظبة 10") as ParseResult.Correction
        assertEquals(EditValue.Score(35.0), multi.newValue)
        assertEquals(
            ComponentScores(assessment = 15.0, homework = 10.0, attendance = 10.0),
            multi.components
        )

        val invalid = parse("لأ الواجب حداشر") as ParseResult.InvalidGrade
        assertEquals(GradeComponent.HOMEWORK, invalid.component)

        // تصحيح مجموع كما كان
        val total = parse("لأ الدرجة تمنتاشر") as ParseResult.Correction
        assertEquals(EditValue.Score(18.0), total.newValue)
        assertNull(total.components)
    }

    @Test
    fun `نواقص والتباسات الخانات أسئلة لا افتراض`() {
        val needGrade = parse("سجل أحمد الأسبوع 5 واجب") as ParseResult.NeedGrade
        assertEquals(GradeComponent.HOMEWORK, needGrade.component)
        assertEquals(5, needGrade.week)

        val needWeek = parse("أحمد تقييم 15 واجب 10 مواظبة 10", ctxNoWeek)
        assertTrue(needWeek is ParseResult.NeedWeek)

        // خانة مكررة بقيمتين، ومجموع وخانات معًا: التباس مرفوض
        assertTrue(
            parse("أحمد الأسبوع 5 واجب 8 واجب 10") is ParseResult.Unknown
        )
        assertTrue(
            parse("أحمد الأسبوع 5 تقييم 15 مجموع 35") is ParseResult.Unknown
        )
        // أسبوع غير مسموح مع خانات يُرفض صراحة
        assertTrue(parse("أحمد الأسبوع 6 تقييم 15") is ParseResult.InvalidWeek)
        // اسم غير موجود مع خانات لا يتحول لطالب وهمي
        assertTrue(parse("زيد الأسبوع 5 تقييم 15") is ParseResult.NotFound)
    }
}
