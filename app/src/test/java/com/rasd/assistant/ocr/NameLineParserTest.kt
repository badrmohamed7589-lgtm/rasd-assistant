package com.rasd.assistant.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NameLineParserTest {

    private fun names(text: String): List<String> =
        NameLineParser.parseText(text).suggestions.map { it.text }

    @Test
    fun `عناوين السجل وأرقام الأعمدة تُرفض والأسماء تبقى بترتيبها`() {
        val result = NameLineParser.parseText(
            """
            سجل رصد الدرجات
            فصل 1/3 لغة عربية
            م
            اسم الطالب
            الأسبوع الأول
            التقييم الأسبوعي
            كراس الواجب
            مواظبة وسلوك
            المجموع
            20 10 10
            ١ أحمد محمد علي
            2 فاطمة الزهراء حسن
            ٣ مريم خالد إبراهيم
            """.trimIndent()
        )
        assertEquals(
            listOf("أحمد محمد علي", "فاطمة الزهراء حسن", "مريم خالد إبراهيم"),
            result.suggestions.map { it.text }
        )
        assertEquals(listOf(1, 2, 3), result.suggestions.map { it.seatNumberHint })
        assertTrue(result.suggestions.all { it.warnings.isEmpty() })
        assertEquals(10, result.rejected.size)
        assertTrue(result.rejected.any { it.reason == RejectReason.HEADER })
        assertTrue(result.rejected.any { it.reason == RejectReason.NUMBERS_ONLY })
    }

    @Test
    fun `صور رقم الجلوس حول الاسم`() {
        val cases = listOf(
            "12. أحمد محمد" to ("أحمد محمد" to 12),
            "١٢- فاطمة علي" to ("فاطمة علي" to 12),
            "مريم خالد 7" to ("مريم خالد" to 7),
            "8سارة أحمد" to ("سارة أحمد" to 8),
            "أحمد محمد" to ("أحمد محمد" to null)
        )
        for ((input, expected) in cases) {
            val suggestion = NameLineParser.parseText(input).suggestions.single()
            assertEquals(input, expected.first, suggestion.text)
            assertEquals(input, expected.second, suggestion.seatNumberHint)
        }
    }

    @Test
    fun `درجات تسربت داخل السطر تُنزع ولا تأكل الاسم`() {
        assertEquals(listOf("أحمد محمد"), names("أحمد 18 محمد"))
        assertEquals(listOf("أحمد محمد"), names("أحمد محمد 18 9"))
        assertEquals(listOf("فاطمة علي"), names("| فاطمة علي |"))
    }

    @Test
    fun `أسطر بلا اسم عربي تُرفض بسبب واضح`() {
        val result = NameLineParser.parseText(
            """
            XYZ
            18.5
            ١/٣
            ع
            """.trimIndent()
        )
        assertTrue(result.suggestions.isEmpty())
        assertEquals(
            listOf(
                RejectReason.NO_ARABIC,
                RejectReason.NUMBERS_ONLY,
                RejectReason.NUMBERS_ONLY,
                RejectReason.TOO_SHORT
            ),
            result.rejected.map { it.reason }
        )
    }

    @Test
    fun `حروف لاتينية غريبة تُنزع مع تنبيه لا حذف للاسم`() {
        val suggestion = NameLineParser.parseText("Ahmed أحمد محمد").suggestions.single()
        assertEquals("أحمد محمد", suggestion.text)
        assertTrue(NameWarning.CONTAINS_FOREIGN_CHARS in suggestion.warnings)
    }

    @Test
    fun `التشكيل والتطويل يُنزعان والحروف الأصلية تبقى للعرض`() {
        assertEquals(listOf("محمد علي"), names("مُحَمَّد علي"))
        assertEquals(listOf("أحمد محمد"), names("أحمـــد محمد"))
        assertEquals(listOf("فاطمة الزهراء"), names("فاطمة الزهراء"))
    }

    @Test
    fun `اسم كلمة واحدة وسطر طويل يبقيان مع تنبيه`() {
        val single = NameLineParser.parseText("علي").suggestions.single()
        assertTrue(NameWarning.SINGLE_WORD in single.warnings)

        val long = NameLineParser.parseText("أحمد محمد علي حسن خالد إبراهيم سامي")
            .suggestions.single()
        assertTrue(NameWarning.LONG_LINE in long.warnings)
    }

    @Test
    fun `المكرر يبقى مع تنبيه لأن طالبين قد يحملان نفس الاسم`() {
        val result = NameLineParser.parseText("أحمد محمد\nأحمد محمد")
        assertEquals(2, result.suggestions.size)
        assertTrue(result.suggestions[0].warnings.isEmpty())
        assertTrue(NameWarning.DUPLICATE in result.suggestions[1].warnings)
    }

    @Test
    fun `كسر تسلسل أرقام الجلوس ينبّه ولا يحذف`() {
        val result = NameLineParser.parseText(
            "1 أحمد محمد\n2 فاطمة علي\n4 مريم خالد"
        )
        assertEquals(3, result.suggestions.size)
        assertTrue(NameWarning.SEAT_SEQUENCE_BREAK in result.suggestions[2].warnings)
    }

    @Test
    fun `ثقة منخفضة تنبّه وتبقي الاسم للمراجعة`() {
        val result = NameLineParser.parse(
            OcrResult(
                engineId = "tesseract-ara",
                lines = listOf(
                    OcrLine("أحمد محمد", confidence = 42f),
                    OcrLine("فاطمة علي", confidence = 91f)
                ),
                rawText = "أحمد محمد\nفاطمة علي",
                meanConfidence = 66.5f
            )
        )
        assertEquals(2, result.suggestions.size)
        assertTrue(NameWarning.LOW_CONFIDENCE in result.suggestions[0].warnings)
        assertTrue(result.suggestions[1].warnings.isEmpty())
        assertEquals(42f, result.suggestions[0].confidence)
    }

    @Test
    fun `الأسطر ذات المواضع تُرتب رأسيًا كترتيب الصورة`() {
        val result = NameLineParser.parse(
            OcrResult(
                engineId = "tesseract-ara",
                lines = listOf(
                    OcrLine("مريم خالد", bounds = OcrRect(0, 300, 200, 340)),
                    OcrLine("أحمد محمد", bounds = OcrRect(0, 100, 200, 140)),
                    OcrLine("فاطمة علي", bounds = OcrRect(0, 200, 200, 240))
                ),
                rawText = ""
            )
        )
        assertEquals(
            listOf("أحمد محمد", "فاطمة علي", "مريم خالد"),
            result.suggestions.map { it.text }
        )
        // فهرس المصدر يبقى أثرًا للسطر الأصلي رغم إعادة الترتيب.
        assertEquals(listOf(1, 2, 0), result.suggestions.map { it.sourceLineIndex })
    }
}
