package com.rasd.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ComponentScoresTest {

    @Test
    fun `حدود الخانات عشرون وعشرة وعشرة ومجموعها أربعون`() {
        assertEquals(20.0, GradeComponent.ASSESSMENT.maxScore, 1e-9)
        assertEquals(10.0, GradeComponent.HOMEWORK.maxScore, 1e-9)
        assertEquals(10.0, GradeComponent.ATTENDANCE.maxScore, 1e-9)
        assertEquals(40.0, GradeComponent.TOTAL_MAX_SCORE, 1e-9)
        assertEquals(
            40.0,
            GradeComponent.entries.sumOf { it.maxScore },
            1e-9
        )
    }

    @Test
    fun `المجموع تلقائي من الخانات الحاضرة فقط`() {
        val full = ComponentScores(assessment = 15.0, homework = 10.0, attendance = 10.0)
        assertEquals(35.0, full.total, 1e-9)
        assertTrue(full.isComplete)
        assertEquals(3, full.presentCount)

        val partial = ComponentScores(homework = 8.5)
        assertEquals(8.5, partial.total, 1e-9)
        assertFalse(partial.isComplete)
        assertFalse(partial.isEmpty)
        assertNull(partial.assessment)

        assertEquals(0.0, ComponentScores.EMPTY.total, 1e-9)
        assertTrue(ComponentScores.EMPTY.isEmpty)
    }

    @Test
    fun `كل خانة تُتحقق ضد حدها وخطوة النصف بلا قص`() {
        for ((component, valid) in listOf(
            GradeComponent.ASSESSMENT to listOf(0.0, 0.5, 19.5, 20.0),
            GradeComponent.HOMEWORK to listOf(0.0, 9.5, 10.0),
            GradeComponent.ATTENDANCE to listOf(0.0, 5.5, 10.0)
        )) {
            for (value in valid) {
                assertTrue("$component $value", isValidComponent(value, component))
            }
        }
        val invalid = listOf(
            Triple(GradeComponent.ASSESSMENT, 20.5, GradeInvalidReason.OUT_OF_RANGE),
            Triple(GradeComponent.HOMEWORK, 10.5, GradeInvalidReason.OUT_OF_RANGE),
            Triple(GradeComponent.ATTENDANCE, 15.0, GradeInvalidReason.OUT_OF_RANGE),
            Triple(GradeComponent.HOMEWORK, -0.5, GradeInvalidReason.OUT_OF_RANGE),
            Triple(GradeComponent.ASSESSMENT, 15.25, GradeInvalidReason.NOT_HALF_STEP),
            Triple(GradeComponent.ATTENDANCE, 8.1, GradeInvalidReason.NOT_HALF_STEP)
        )
        for ((component, value, reason) in invalid) {
            val result = validateComponent(value, component)
            assertTrue("$component $value", result is GradeValidation.Invalid)
            assertEquals(reason, (result as GradeValidation.Invalid).reason)
        }
        // بناء خانات فاسدة مرفوض أصلًا في النموذج
        try {
            ComponentScores(homework = 11.0)
            fail("كان يجب رفض واجب فوق 10")
        } catch (expected: IllegalArgumentException) {
            // متوقع
        }
    }

    @Test
    fun `ضبط ومسح ودمج خانة دون مساس بالباقي`() {
        val start = ComponentScores(assessment = 15.0, homework = 10.0)
        val edited = start.with(GradeComponent.HOMEWORK, 8.0)
        assertEquals(15.0, edited.assessment!!, 1e-9)
        assertEquals(8.0, edited.homework!!, 1e-9)
        assertEquals(23.0, edited.total, 1e-9)

        val cleared = edited.with(GradeComponent.HOMEWORK, null)
        assertNull(cleared.homework)
        assertEquals(15.0, cleared.total, 1e-9)

        val merged = start.mergedWith(ComponentScores(attendance = 9.0))
        assertEquals(34.0, merged.total, 1e-9)
        assertTrue(merged.isComplete)
    }

    @Test
    fun `حالة الأسبوع بخانات ومجموع قديم وغياب وممسوح`() {
        val components = WeekGrade(
            components = ComponentScores(assessment = 15.0, homework = 10.0)
        )
        assertEquals(25.0, components.effectiveValue, 1e-9)
        assertTrue(components.isObserved)
        assertFalse(components.isLegacyTotalOnly)
        assertEquals("25", components.displaySymbol)
        assertEquals("15", components.componentSymbol(GradeComponent.ASSESSMENT))
        assertEquals("—", components.componentSymbol(GradeComponent.ATTENDANCE))
        assertEquals(GradeState.Recorded(25.0), components.toGradeState())

        // مجموع قديم بلا خانات يبقى مجموعًا ولا يُوزَّع
        val legacy = WeekGrade(legacyTotal = 33.5)
        assertTrue(legacy.isLegacyTotalOnly)
        assertEquals(33.5, legacy.effectiveValue, 1e-9)
        assertEquals("—", legacy.componentSymbol(GradeComponent.ASSESSMENT))
        assertEquals("33.5", legacy.displaySymbol)
        assertEquals(legacy, WeekGrade.fromGradeState(GradeState.Recorded(33.5)))

        val absent = WeekGrade.ABSENT
        assertEquals(0.0, absent.effectiveValue, 1e-9)
        assertTrue(absent.isObserved)
        assertEquals("غ", absent.componentSymbol(GradeComponent.HOMEWORK))
        assertEquals(GradeState.Absent, absent.toGradeState())

        val deleted = WeekGrade(
            components = ComponentScores(assessment = 15.0),
            isDeleted = true
        )
        assertEquals(0.0, deleted.effectiveValue, 1e-9)
        assertFalse(deleted.isObserved)
        assertEquals("—", deleted.displaySymbol)
        assertEquals(GradeState.Deleted, deleted.toGradeState())

        assertFalse(WeekGrade.UNRECORDED.isObserved)
        assertEquals("—", WeekGrade.UNRECORDED.displaySymbol)

        // اجتماع مجموع قديم وخانات أو غياب وخانات مرفوض بنيويًا
        for (build in listOf<() -> WeekGrade>(
            { WeekGrade(components = ComponentScores(homework = 5.0), legacyTotal = 20.0) },
            { WeekGrade(components = ComponentScores(homework = 5.0), isAbsent = true) }
        )) {
            try {
                build()
                fail("كان يجب رفض حالة متناقضة")
            } catch (expected: IllegalArgumentException) {
                // متوقع
            }
        }
    }

    @Test
    fun `المتوسط على مجموع الأسابيع كما هو بخانات ومجموع قديم وغياب`() {
        val result = AverageCalculator.computeWeekGrades(
            mapOf(
                // 15 + 10 + 10 = 35
                2 to WeekGrade(
                    components = ComponentScores(
                        assessment = 15.0, homework = 10.0, attendance = 10.0
                    )
                ),
                // مجموع قديم بلا خانات
                3 to WeekGrade(legacyTotal = 25.0),
                4 to WeekGrade.ABSENT,
                // خانة واحدة فقط تساهم بقيمتها
                5 to WeekGrade(components = ComponentScores(homework = 8.0)),
                // أسبوع خارج القائمة مستبعد ومحفوظ
                6 to WeekGrade(legacyTotal = 40.0)
            )
        )
        assertEquals(68.0, result.sum, 1e-9)
        assertEquals(68.0 / 12, result.average, 1e-9)
        assertEquals(4, result.observedCount)
        assertEquals(68.0 / 4, result.observedAverage!!, 1e-9)
        assertEquals(1, result.absentCount)
        assertEquals(3, result.recordedCount)
    }
}
