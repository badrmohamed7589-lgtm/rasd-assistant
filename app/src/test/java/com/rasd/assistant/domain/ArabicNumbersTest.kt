package com.rasd.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArabicNumbersTest {

    @Test
    fun `كلمات الأرقام المصرية من صفر إلى أربعين`() {
        val cases = listOf(
            "صفر" to 0.0, "واحد" to 1.0, "اتنين" to 2.0, "تلاتة" to 3.0,
            "أربعة" to 4.0, "خمسة" to 5.0, "ستة" to 6.0, "سبعة" to 7.0,
            "تمانية" to 8.0, "تسعة" to 9.0, "عشرة" to 10.0, "حداشر" to 11.0,
            "اتناشر" to 12.0, "تلتاشر" to 13.0, "أربعتاشر" to 14.0,
            "خمستاشر" to 15.0, "ستاشر" to 16.0, "سبعتاشر" to 17.0,
            "تمنتاشر" to 18.0, "تسعتاشر" to 19.0, "عشرين" to 20.0,
            "واحد وعشرين" to 21.0, "اتنين وعشرين" to 22.0, "تلاتة وعشرين" to 23.0,
            "أربعة وعشرين" to 24.0, "خمسة وعشرين" to 25.0, "ستة وعشرين" to 26.0,
            "سبعة وعشرين" to 27.0, "تمانية وعشرين" to 28.0, "تسعة وعشرين" to 29.0,
            "تلاتين" to 30.0, "واحد وتلاتين" to 31.0, "اتنين وتلاتين" to 32.0,
            "تلاتة وتلاتين" to 33.0, "أربعة وتلاتين" to 34.0, "خمسة وتلاتين" to 35.0,
            "ستة وتلاتين" to 36.0, "سبعة وتلاتين" to 37.0, "تمانية وتلاتين" to 38.0,
            "تسعة وتلاتين" to 39.0, "أربعين" to 40.0
        )
        for ((input, expected) in cases) {
            assertEquals(input, expected, ArabicNumbers.parseText(input)!!, 1e-9)
        }
    }

    @Test
    fun `صيغ فصحى وبدائل`() {
        val cases = listOf(
            "زيرو" to 0.0, "ثلاثة" to 3.0, "أربعة عشر" to 14.0, "خمسة عشر" to 15.0,
            "أحد عشر" to 11.0, "اثنا عشر" to 12.0, "عشرون" to 20.0,
            "ثلاثون" to 30.0, "أربعون" to 40.0, "خمسة وأربعون" to 45.0,
            "خمسة و عشرين" to 25.0, "عشرين وخمسة" to 25.0, "مية" to 100.0
        )
        for ((input, expected) in cases) {
            assertEquals(input, expected, ArabicNumbers.parseText(input)!!, 1e-9)
        }
    }

    @Test
    fun `تمنتاشر لا تلتبس بتمانية`() {
        assertEquals(18.0, ArabicNumbers.parseText("تمنتاشر")!!, 1e-9)
        assertEquals(8.0, ArabicNumbers.parseText("تمانية")!!, 1e-9)
    }

    @Test
    fun `أرقام مكتوبة بكل الصور وكسور`() {
        val cases = listOf(
            "18" to 18.0, "١٨" to 18.0, "۱۸" to 18.0, "18.5" to 18.5,
            "18,5" to 18.5, "١٨٫٥" to 18.5, "نص" to 0.5, "ربع" to 0.25,
            "تمنتاشر ونص" to 18.5, "خمسة وعشرين ونص" to 25.5,
            "عشرين ونص" to 20.5, "تمنتاشر فاصلة خمسة" to 18.5,
            "تمنتاشر فاصلة خمسة وعشرين" to 18.25,
            "تمنتاشر فاصلة صفر خمسة" to 18.05,
            "18 فاصلة 25" to 18.25, "سالب خمسة" to -5.0, "-5" to -5.0,
            "صفر ونص" to 0.5
        )
        for ((input, expected) in cases) {
            assertEquals(input, expected, ArabicNumbers.parseText(input)!!, 1e-9)
        }
    }

    @Test
    fun `غير الأرقام يرجع null`() {
        for (input in listOf("", "كلام", "أحمد", "تمنتاشر كلام", "درجة")) {
            assertNull(input, ArabicNumbers.parseText(input))
        }
    }

    @Test
    fun `نطق الأعداد الصحيحة بالمصري`() {
        val cases = listOf(
            0 to "صفر", 1 to "واحد", 2 to "اتنين", 8 to "تمانية", 10 to "عشرة",
            11 to "حداشر", 18 to "تمنتاشر", 19 to "تسعتاشر", 20 to "عشرين",
            21 to "واحد وعشرين", 25 to "خمسة وعشرين", 30 to "تلاتين",
            39 to "تسعة وتلاتين", 40 to "أربعين", 50 to "خمسين", 99 to "تسعة وتسعين"
        )
        for ((input, expected) in cases) {
            assertEquals("$input", expected, ArabicNumbers.speakInt(input))
        }
    }

    @Test
    fun `نطق المتوسط بدقة`() {
        val cases = listOf(
            18.25 to "تمنتاشر فاصلة خمسة وعشرين",
            18.5 to "تمنتاشر فاصلة خمسة",
            18.05 to "تمنتاشر فاصلة صفر خمسة",
            18.2 to "تمنتاشر فاصلة اتنين",
            20.0 to "عشرين",
            0.0 to "صفر",
            0.5 to "صفر فاصلة خمسة",
            39.75 to "تسعة وتلاتين فاصلة خمسة وسبعين",
            12.333 to "اتناشر فاصلة تلاتة وتلاتين",
            7.08 to "سبعة فاصلة صفر تمانية",
            40.0 to "أربعين"
        )
        for ((input, expected) in cases) {
            assertEquals("$input", expected, ArabicNumbers.speakAverage(input))
        }
    }

    @Test
    fun `النطق ثم التحليل يرجع نفس القيمة`() {
        for (value in listOf(0.0, 0.5, 7.08, 12.33, 18.25, 18.5, 25.75, 39.99, 40.0)) {
            val spoken = ArabicNumbers.speakAverage(value)
            assertEquals(spoken, value, ArabicNumbers.parseText(spoken)!!, 1e-9)
        }
    }
}
