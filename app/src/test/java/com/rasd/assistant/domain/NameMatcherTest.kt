package com.rasd.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NameMatcherTest {

    private val ahmed = Student("1", "أحمد محمد", aliases = listOf("أحمد"), seatNumber = 1)
    private val mohamed = Student("2", "محمد علي", aliases = listOf("محمد"), seatNumber = 2)
    private val fatma = Student("3", "فاطمة الزهراء", aliases = listOf("فاطمة"), seatNumber = 3)
    private val abdelrahman = Student("4", "عبدالرحمن سامي", aliases = listOf("عبدالرحمن"), seatNumber = 4)
    private val mariam = Student("5", "مريم أحمد", seatNumber = 5)
    private val students = listOf(ahmed, mohamed, fatma, abdelrahman, mariam)

    private fun match(text: String, list: List<Student> = students) =
        NameMatcher.match(ArabicText.tokens(text), list)

    @Test
    fun `تطبيع النص`() {
        val cases = listOf(
            "أحمد" to "احمد",
            "إبراهيم" to "ابراهيم",
            "فاطمة" to "فاطمه",
            "على" to "علي",
            "عبد الرحمن" to "عبدالرحمن",
            "عبدالرحمن" to "عبدالرحمن",
            "مُحَمَّد" to "محمد",
            "محمـــد" to "محمد",
            "١٨" to "18",
            "۱۸" to "18",
            "18,5" to "18.5",
            "درجة أحمد؟" to "درجه احمد"
        )
        for ((input, expected) in cases) {
            assertEquals(input, expected, ArabicText.normalize(input))
        }
    }

    @Test
    fun `مطابقة تامة واسم بديل`() {
        val full = match("سجل أحمد محمد الأسبوع 5") as NameMatchResult.Found
        assertEquals(ahmed, full.student)
        assertEquals(MatchKind.EXACT, full.kind)

        val alias = match("سجل أحمد الأسبوع 5") as NameMatchResult.Found
        assertEquals(ahmed, alias.student)
        assertEquals(MatchKind.ALIAS, alias.kind)

        val fatmaAlias = match("متوسط فاطمة") as NameMatchResult.Found
        assertEquals(fatma, fatmaAlias.student)
    }

    @Test
    fun `الاسم الأطول يغلب ولا يلتبس`() {
        val result = match("سجل مريم أحمد الأسبوع 5 درجة 18") as NameMatchResult.Found
        assertEquals(mariam, result.student)
        assertEquals(MatchKind.EXACT, result.kind)
    }

    @Test
    fun `عبدالرحمن بصورتيه`() {
        for (text in listOf("سجل عبدالرحمن الأسبوع 3", "سجل عبد الرحمن الأسبوع 3")) {
            val result = match(text) as NameMatchResult.Found
            assertEquals(text, abdelrahman, result.student)
        }
    }

    @Test
    fun `مطابقة تقريبية بمسافة تحرير واحدة`() {
        val result = match("سجل احمذ الأسبوع 5 درجة 18") as NameMatchResult.Found
        assertEquals(ahmed, result.student)
        assertEquals(MatchKind.FUZZY, result.kind)
    }

    @Test
    fun `اسم بديل مشترك يعني التباس بلا تخمين`() {
        val twoAhmeds = listOf(
            Student("1", "أحمد محمد", aliases = listOf("أحمد")),
            Student("2", "أحمد علي", aliases = listOf("أحمد"))
        )
        val result = match("سجل أحمد الأسبوع 5 درجة 18", twoAhmeds)
        assertTrue(result is NameMatchResult.Ambiguous)
        assertEquals(2, (result as NameMatchResult.Ambiguous).candidates.size)

        // الاسم الكامل يحسم الالتباس
        val resolved = match("سجل أحمد علي الأسبوع 5 درجة 18", twoAhmeds) as NameMatchResult.Found
        assertEquals("2", resolved.student.id)
    }

    @Test
    fun `التباس تقريبي يرجع مرشحين`() {
        val similar = listOf(Student("1", "نورا سامي"), Student("2", "نوره سامي"))
        val result = match("سجل نور الأسبوع 5 درجة 18", similar)
        assertTrue(result is NameMatchResult.Ambiguous)
        assertEquals(2, (result as NameMatchResult.Ambiguous).candidates.size)
    }

    @Test
    fun `اسم غير موجود`() {
        assertTrue(match("سجل زيد الأسبوع 5 درجة 18") is NameMatchResult.NotFound)
        assertTrue(match("سجل الأسبوع 5") is NameMatchResult.NotFound)
    }

    @Test
    fun `مسافة التحرير`() {
        val cases = listOf(
            Triple("احمد", "احمد", 0),
            Triple("احمد", "احمذ", 1),
            Triple("محمد", "محمود", 1),
            Triple("", "احمد", 4),
            Triple("احمد", "", 4),
            Triple("سارة", "ساره", 0) // بعد التطبيع فقط؛ هنا خام فالمسافة 1
        )
        for ((a, b, expected) in cases.dropLast(1)) {
            assertEquals("$a/$b", expected, ArabicText.editDistance(a, b))
        }
        assertEquals(1, ArabicText.editDistance("سارة", "ساره"))
        assertEquals(
            0,
            ArabicText.editDistance(ArabicText.normalize("سارة"), ArabicText.normalize("ساره"))
        )
    }
}
