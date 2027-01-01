package com.rasd.assistant.domain

/**
 * تطبيع النص العربي للمطابقة والمحلل:
 * - أرقام هندية (٠-٩) وفارسية (۰-۹) ← لاتينية، وفاصلة عشرية عربية/فاصلة بين رقمين ← نقطة.
 * - حذف التشكيل والتطويل، أإآ←ا، ة←ه، ى←ي، ؤ←و، ئ←ي، حذف الهمزة المفردة.
 * - «عبد الرحمن» و«عبدالرحمن» يصبحان صورة واحدة.
 * التطبيع للمقارنة فقط؛ النص الأصلي يبقى للعرض.
 */
object ArabicText {

    fun normalizeDigits(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            sb.append(
                when (c) {
                    in '٠'..'٩' -> '0' + (c - '٠')
                    in '۰'..'۹' -> '0' + (c - '۰')
                    '٫' -> '.'   // فاصلة عشرية عربية
                    '٬' -> '\u0000' // فاصلة آلاف: تُحذف لاحقًا
                    else -> c
                }
            )
        }
        return sb.toString().replace("\u0000", "")
    }

    fun normalize(text: String): String {
        var s = normalizeDigits(text)
        // فاصلة/نقطة بين رقمين = علامة عشرية: 18,5 ← 18.5
        s = s.replace(Regex("""(\d)[,.](\d)"""), "$1.$2")
        val sb = StringBuilder(s.length)
        for (c in s) {
            when {
                c in '\u064B'..'\u065F' -> Unit        // تشكيل
                c == '\u0670' -> Unit                   // ألف خنجرية
                c == '\u0640' -> Unit                   // تطويل
                c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ' -> sb.append('ا')
                c == 'ة' -> sb.append('ه')
                c == 'ى' -> sb.append('ي')
                c == 'ؤ' -> sb.append('و')
                c == 'ئ' -> sb.append('ي')
                c == 'ء' -> Unit
                c.isLetterOrDigit() || c == '.' || c == '-' -> sb.append(c)
                else -> sb.append(' ')
            }
        }
        s = sb.toString()
        // نقطة ليست بين رقمين = ترقيم يُحذف
        s = s.replace(Regex("""(?<!\d)\.|\.(?!\d)"""), " ")
        s = s.replace(Regex("""\s+"""), " ").trim()
        // توحيد عبد الرحمن / عبدالرحمن
        s = s.replace("عبد ", "عبد")
        return s
    }

    fun tokens(text: String): List<String> {
        val n = normalize(text)
        return if (n.isEmpty()) emptyList() else n.split(' ')
    }

    /** مسافة تحرير ليفنشتاين بين سلسلتين مطبّعتين. */
    fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }
}

enum class MatchKind { EXACT, ALIAS, FUZZY, HEURISTIC }

sealed class NameMatchResult {
    data class Found(
        val student: Student,
        val kind: MatchKind,
        /** موضع الاسم في كلمات الأمر المطبّعة، لاستبعاده عند استخراج الدرجة. */
        val start: Int,
        val endExclusive: Int
    ) : NameMatchResult()

    /** أكثر من طالب محتمل: لا تخمين، تُعرض الأسماء المرشحة للسؤال. */
    data class Ambiguous(val candidates: List<Student>) : NameMatchResult()

    object NotFound : NameMatchResult()
}

/**
 * مطابقة اسم منطوق بقائمة طلاب الفصل، بترتيب صارم:
 * مطابقة تامة ← اسم بديل ← مسافة تحرير ≤ 1.
 * الاسم الأطول يغلب الأقصر («مريم أحمد» لا تلتبس بـ«أحمد»)،
 * وأي تعادل بين طالبين مختلفين = [NameMatchResult.Ambiguous] بلا تخمين.
 */
object NameMatcher {

    private val stopwords = setOf(
        "سجل", "رصد", "حط", "اكتب", "درجه", "درجته", "درجتها", "الاسبوع", "اسبوع",
        "متوسط", "متوسطه", "متوسطها", "غياب", "غايب", "امسح", "امسحها", "احذف", "احذفها",
        "شيل", "شيلها", "عدل", "غير", "صحح", "خليها", "هات", "رجع", "كام", "في", "من",
        "الي", "اخر", "حاجه", "تراجع", "تمام", "ايوه", "لا", "الغاء", "الغا", "احفظ", "مفيش",
        "صفر", "زيرو", "شرطه", "داش", "كل", "جميع", "الفصل", "الطلاب", "الطالب",
        "تقييم", "التقييم", "واجب", "الواجب", "كراس", "الكراس", "مواظبه", "المواظبه",
        "سلوك", "السلوك", "مجموع", "المجموع"
    )

    private data class Hit(
        val student: Student,
        val kind: MatchKind,
        val start: Int,
        val endExclusive: Int
    )

    fun match(tokens: List<String>, students: List<Student>): NameMatchResult {
        if (tokens.isEmpty() || students.isEmpty()) return NameMatchResult.NotFound

        val exactHits = mutableListOf<Hit>()
        for (student in students) {
            val nameTokens = ArabicText.tokens(student.name)
            findOccurrences(tokens, nameTokens).forEach { start ->
                exactHits += Hit(student, MatchKind.EXACT, start, start + nameTokens.size)
            }
            // الأسماء البديلة، والاسم الأول وحده كصورة بديلة ضمنية
            // (التباسه بين طالبين يُكشف ولا يُخمَّن).
            val aliasForms = student.aliases +
                if (nameTokens.size > 1) listOf(nameTokens.first()) else emptyList()
            for (alias in aliasForms) {
                val aliasTokens = ArabicText.tokens(alias)
                findOccurrences(tokens, aliasTokens).forEach { start ->
                    exactHits += Hit(student, MatchKind.ALIAS, start, start + aliasTokens.size)
                }
            }
        }
        if (exactHits.isNotEmpty()) {
            val longest = exactHits.maxOf { it.endExclusive - it.start }
            val best = exactHits.filter { it.endExclusive - it.start == longest }
            val exactOnly = best.filter { it.kind == MatchKind.EXACT }
            val pool = if (exactOnly.isNotEmpty()) exactOnly else best
            val distinct = pool.distinctBy { it.student.id }
            return if (distinct.size == 1) {
                val h = distinct[0]
                NameMatchResult.Found(h.student, h.kind, h.start, h.endExclusive)
            } else {
                NameMatchResult.Ambiguous(distinct.map { it.student })
            }
        }

        // مطابقة تقريبية: مسافة تحرير ≤ 1 على الاسم ملتصقًا بلا مسافات.
        var bestDistance = Int.MAX_VALUE
        val fuzzyHits = mutableListOf<Hit>()
        for (student in students) {
            val nameTokens = ArabicText.tokens(student.name)
            val forms = listOf(student.name) + student.aliases +
                if (nameTokens.size > 1) listOf(nameTokens.first()) else emptyList()
            for (form in forms) {
                val formTokens = ArabicText.tokens(form)
                if (formTokens.isEmpty()) continue
                val joined = formTokens.joinToString("")
                if (joined.length < 3) continue
                for (start in 0..tokens.size - formTokens.size) {
                    val window = tokens.subList(start, start + formTokens.size)
                    if (window.any { it in stopwords || ArabicNumbers.isNumberToken(it) }) continue
                    val distance = ArabicText.editDistance(window.joinToString(""), joined)
                    if (distance in 1..1) {
                        if (distance < bestDistance) {
                            bestDistance = distance
                            fuzzyHits.clear()
                        }
                        if (distance == bestDistance) {
                            fuzzyHits += Hit(student, MatchKind.FUZZY, start, start + formTokens.size)
                        }
                    }
                }
            }
        }
        if (fuzzyHits.isEmpty()) return NameMatchResult.NotFound
        val distinct = fuzzyHits.distinctBy { it.student.id }
        return if (distinct.size == 1) {
            val h = distinct[0]
            NameMatchResult.Found(h.student, MatchKind.FUZZY, h.start, h.endExclusive)
        } else {
            NameMatchResult.Ambiguous(distinct.map { it.student })
        }
    }

    private fun findOccurrences(tokens: List<String>, phrase: List<String>): List<Int> {
        if (phrase.isEmpty() || phrase.size > tokens.size) return emptyList()
        val result = mutableListOf<Int>()
        for (start in 0..tokens.size - phrase.size) {
            if (tokens.subList(start, start + phrase.size) == phrase) result += start
        }
        return result
    }
}
