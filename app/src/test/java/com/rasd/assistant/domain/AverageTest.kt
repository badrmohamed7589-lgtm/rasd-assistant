package com.rasd.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AverageTest {

    @Test
    fun `الأسابيع المسموحة فقط`() {
        assertEquals(listOf(2, 3, 4, 5, 7, 8, 9, 10, 11, 13, 14, 15), AllowedWeeks.weeks)
        assertEquals(12, AllowedWeeks.COUNT)
        for (week in listOf(2, 3, 4, 5, 7, 8, 9, 10, 11, 13, 14, 15)) {
            assertTrue("$week", AllowedWeeks.isAllowed(week))
        }
        for (week in listOf(0, 1, 6, 12, 16, -1, 100)) {
            assertTrue("$week", !AllowedWeeks.isAllowed(week))
        }
    }

    @Test
    fun `المتوسط دائمًا مجموع على اثني عشر`() {
        // أسبوع واحد مرصود 36 والباقي غير مرصود: الأساسي 3، والمرصود فقط 36
        val one = AverageCalculator.compute(mapOf(5 to GradeState.Recorded(36.0)))
        assertEquals(36.0, one.sum, 1e-9)
        assertEquals(3.0, one.average, 1e-9)
        assertEquals(36.0, one.observedAverage!!, 1e-9)
        assertEquals(1, one.observedCount)
        assertEquals(11, one.unrecordedCount)

        // كل الأسابيع 24: المتوسطان متساويان
        val full = AverageCalculator.compute(
            AllowedWeeks.weeks.associateWith { GradeState.Recorded(24.0) }
        )
        assertEquals(24.0, full.average, 1e-9)
        assertEquals(24.0, full.observedAverage!!, 1e-9)
        assertEquals(12, full.recordedCount)
    }

    @Test
    fun `الغياب صفر مرصود وغير المرصود والممسوح صفر غير مرصود`() {
        val result = AverageCalculator.compute(
            mapOf(
                2 to GradeState.Recorded(20.0),
                3 to GradeState.Absent,
                4 to GradeState.Deleted,
                5 to GradeState.Unrecorded
            )
        )
        assertEquals(20.0, result.sum, 1e-9)
        assertEquals(20.0 / 12, result.average, 1e-9)
        assertEquals(10.0, result.observedAverage!!, 1e-9) // (20+0)/2
        assertEquals(2, result.observedCount)
        assertEquals(1, result.absentCount)
        assertEquals(10, result.unrecordedCount)
    }

    @Test
    fun `لا شيء مرصود بعد`() {
        val empty = AverageCalculator.compute(emptyMap())
        assertEquals(0.0, empty.average, 1e-9)
        assertNull(empty.observedAverage)
        assertEquals(0, empty.observedCount)
    }

    @Test
    fun `أنصاف الدرجات والنهاية العظمى`() {
        val result = AverageCalculator.computeList(
            listOf(GradeState.Recorded(40.0), GradeState.Recorded(39.5), GradeState.Recorded(0.5))
        )
        assertEquals(80.0, result.sum, 1e-9)
        assertEquals(80.0 / 12, result.average, 1e-9)
    }

    @Test
    fun `أسبوع غير مسموح في الخريطة مستبعد لا خطأ`() {
        // الأسابيع قابلة للتعديل: درجة أسبوع خارج القائمة محفوظة ومستبعدة
        val result = AverageCalculator.compute(mapOf(6 to GradeState.Recorded(10.0)))
        assertEquals(0.0, result.sum, 1e-9)
        assertEquals(0.0, result.average, 1e-9)
    }

    @Test
    fun `رموز العرض`() {
        assertEquals("غ", GradeState.Absent.displaySymbol)
        assertEquals("—", GradeState.Unrecorded.displaySymbol)
        assertEquals("—", GradeState.Deleted.displaySymbol)
        assertEquals("18", GradeState.Recorded(18.0).displaySymbol)
        assertEquals("18.5", GradeState.Recorded(18.5).displaySymbol)
    }

    @Test
    fun `التحقق من الدرجة بلا قص`() {
        for (valid in listOf(0.0, 0.5, 18.5, 39.5, 40.0)) {
            assertTrue("$valid", validateGrade(valid) is GradeValidation.Valid)
        }
        val invalid = listOf(
            40.5 to GradeInvalidReason.OUT_OF_RANGE,
            45.0 to GradeInvalidReason.OUT_OF_RANGE,
            -0.5 to GradeInvalidReason.OUT_OF_RANGE,
            18.25 to GradeInvalidReason.NOT_HALF_STEP,
            18.1 to GradeInvalidReason.NOT_HALF_STEP
        )
        for ((value, reason) in invalid) {
            val result = validateGrade(value)
            assertTrue("$value", result is GradeValidation.Invalid)
            assertEquals("$value", reason, (result as GradeValidation.Invalid).reason)
        }
        assertTrue(validateGrade(Double.NaN) is GradeValidation.Invalid)
        // نهاية عظمى مضبوطة لفصل آخر
        assertTrue(validateGrade(20.0, maxScore = 20.0) is GradeValidation.Valid)
        assertTrue(validateGrade(20.5, maxScore = 20.0) is GradeValidation.Invalid)
    }
}
