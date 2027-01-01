package com.rasd.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** الأسابيع المسموحة قابلة للتعديل من الإعدادات (قرار بدر 2027-01-01). */
class WeeksConfigTest {

    @Test
    fun `الافتراضي اثنا عشر أسبوعًا`() {
        assertEquals(AllowedWeeks.weeks, WeeksConfig.DEFAULT.weeks)
        assertEquals(12, WeeksConfig.DEFAULT.count)
        assertEquals("2,3,4,5,7,8,9,10,11,13,14,15", WeeksConfig.DEFAULT.serialize())
        assertEquals(WeeksConfig.DEFAULT, WeeksConfig.parse(WeeksConfig.DEFAULT.serialize()))
    }

    @Test
    fun `نص تالف أو فارغ يرجع للافتراضي`() {
        assertEquals(WeeksConfig.DEFAULT, WeeksConfig.parse(null))
        assertEquals(WeeksConfig.DEFAULT, WeeksConfig.parse(""))
        assertEquals(WeeksConfig.DEFAULT, WeeksConfig.parse("abc"))
        assertEquals(listOf(2, 5), WeeksConfig.parse("5,2,2").weeks)
    }

    @Test
    fun `إضافة وحذف أسابيع مرتبة وحذف الأخير مرفوض`() {
        val added = WeeksConfig.DEFAULT.withWeek(6)
        assertEquals(listOf(2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 14, 15), added.weeks)
        assertEquals(added, added.withWeek(6))
        assertEquals(WeeksConfig.DEFAULT, added.withoutWeek(6))
        try {
            WeeksConfig(listOf(5)).withoutWeek(5)
            fail("حذف آخر أسبوع يجب أن يُرفض")
        } catch (expected: IllegalArgumentException) {
            assertTrue(true)
        }
    }

    @Test
    fun `قائمة غير صالحة مرفوضة`() {
        for (bad in listOf(emptyList(), listOf(0), listOf(53), listOf(5, 5), listOf(7, 5))) {
            try {
                WeeksConfig(bad)
                fail("قائمة غير صالحة قُبلت: $bad")
            } catch (expected: IllegalArgumentException) {
                assertTrue(true)
            }
        }
    }

    @Test
    fun `المتوسط على عدد الأسابيع الحالي ودرجات الخارج مستبعدة`() {
        val grades = mapOf(
            2 to GradeState.Recorded(30.0),
            3 to GradeState.Recorded(30.0),
            5 to GradeState.Absent,
            7 to GradeState.Recorded(40.0) // أسبوع محذوف من القائمة: مستبعد لا ممسوح
        )
        val result = AverageCalculator.compute(grades, weeks = listOf(2, 3, 5))
        assertEquals(60.0, result.sum, 1e-9)
        assertEquals(20.0, result.average, 1e-9) // 60 ÷ 3 لا ÷ 12
        assertEquals(3, result.totalWeeks)
        assertEquals(20.0, result.observedAverage!!, 1e-9)

        // إعادة الأسبوع تعيد درجته للمتوسط تلقائيًا
        val restored = AverageCalculator.compute(grades, weeks = listOf(2, 3, 5, 7))
        assertEquals(100.0, restored.sum, 1e-9)
        assertEquals(25.0, restored.average, 1e-9)
    }

    @Test
    fun `المحلل يحترم قائمة الأسابيع المخصصة`() {
        val student = Student(id = "1", name = "أحمد سامي", seatNumber = 1)
        val custom = ParserContext(
            students = listOf(student),
            allowedWeeks = listOf(1, 2, 3)
        )
        val ok = CommandParser.parse("سجل أحمد سامي أسبوع 1 درجة 30", custom)
        assertTrue("أسبوع 1 مسموح في القائمة المخصصة: $ok", ok is ParseResult.Record)
        val bad = CommandParser.parse("سجل أحمد سامي أسبوع 5 درجة 30", custom)
        assertTrue("أسبوع 5 خارج القائمة المخصصة: $bad", bad is ParseResult.InvalidWeek)
    }
}

class AverageEditableTest {

    @Test
    fun `المقسوم عليه مستقل عن عدد الأسابيع`() {
        val grades = mapOf(2 to GradeState.Recorded(30.0), 3 to GradeState.Recorded(30.0))
        // تلقائي: ÷ عدد الأسابيع المسموحة
        assertEquals(20.0, AverageCalculator.compute(grades, listOf(2, 3, 5)).average, 1e-9)
        // يدوي: ÷ 10 رغم أن الأسابيع 3
        val manual = AverageCalculator.compute(grades, listOf(2, 3, 5), divisor = 10)
        assertEquals(6.0, manual.average, 1e-9)
        assertEquals(10, manual.divisor)
        assertEquals(3, manual.totalWeeks)
    }

    @Test
    fun `تقريب العرض لا يغيّر القيمة`() {
        assertEquals(18.25, roundedAverage(18.25, AverageRounding.EXACT), 1e-9)
        assertEquals(18.5, roundedAverage(18.25, AverageRounding.HALF), 1e-9)
        assertEquals(18.0, roundedAverage(18.24, AverageRounding.HALF), 1e-9)
        assertEquals(18.0, roundedAverage(18.25, AverageRounding.INTEGER), 1e-9)
        assertEquals("18.25", formatAverage(18.25, AverageRounding.EXACT))
        assertEquals("18.5", formatAverage(18.25, AverageRounding.HALF))
        assertEquals("18", formatAverage(18.25, AverageRounding.INTEGER))
    }

    @Test
    fun `المتوسط المعدّل يدويًا يسبق المحسوب ويُميَّز`() {
        assertEquals("35.00*", formatAverage(18.25, AverageRounding.EXACT, override = 35.0))
        assertEquals("35*", formatAverage(18.25, AverageRounding.INTEGER, override = 35.0))
        assertEquals(AverageRounding.EXACT, AverageRounding.fromName("غير معروف"))
        assertEquals(AverageRounding.HALF, AverageRounding.fromName("HALF"))
    }
}
