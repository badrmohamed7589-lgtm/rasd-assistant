package com.rasd.assistant.ocr

import com.rasd.assistant.domain.ArabicText

/** تنبيهات مراجعة على اسم مقترح: تُعرض لبدر ولا تحذف الاسم صامتًا أبدًا. */
enum class NameWarning {
    /** ثقة المحرك أقل من العتبة: راجع الحروف مقابل الصورة. */
    LOW_CONFIDENCE,

    /** كلمة واحدة: قد يكون اسمًا ناقصًا أو بقية عنوان. */
    SINGLE_WORD,

    /** أكثر من 5 كلمات: غالبًا سطر مدمج أو عنوان تسرب. */
    LONG_LINE,

    /** وُجدت حروف لاتينية/رموز غريبة حُذفت من السطر. */
    CONTAINS_FOREIGN_CHARS,

    /** نفس الاسم المطبّع ظهر قبلًا: قد يكون طالبين بنفس الاسم أو تكرار قراءة. */
    DUPLICATE,

    /** رقم الجلوس المقروء كسر التسلسل (فجوة أو رجوع): قد يكون سطرًا سقط أو زاد. */
    SEAT_SEQUENCE_BREAK
}

/** سبب رفض سطر من الاقتراحات. الأسطر المرفوضة تُبلَّغ لا تُخفى. */
enum class RejectReason {
    EMPTY,
    NO_ARABIC,
    NUMBERS_ONLY,
    HEADER,
    TOO_SHORT
}

/**
 * اسم مقترح واحد بترتيب ظهوره في الصورة.
 * @param text الاسم منظفًا مع الحفاظ على حروفه الأصلية (ة/ى/أ كما قُرئت)؛
 *   التطبيع للمقارنة فقط ولا يغيّر العرض.
 * @param seatNumberHint رقم جلوس قُرئ بجوار الاسم إن وُجد، للتحقق من
 *   التسلسل فقط؛ ترتيب الحفظ يبقى ترتيب القائمة بعد مراجعة بدر.
 */
data class NameSuggestion(
    val text: String,
    val confidence: Float?,
    val sourceLineIndex: Int,
    val seatNumberHint: Int? = null,
    val warnings: Set<NameWarning> = emptySet()
)

/** سطر رُفض من الاقتراحات مع سببه ونصه الخام، لعرضه عند الطلب. */
data class RejectedLine(
    val rawText: String,
    val sourceLineIndex: Int,
    val reason: RejectReason
)

data class NameParseResult(
    val suggestions: List<NameSuggestion>,
    val rejected: List<RejectedLine>
)

/**
 * نواة تحليل نص OCR لاستخراج أسماء مطبوعة من سجل رصد ورقي. نقية بلا
 * android.* وقابلة للاختبار على JVM.
 *
 * ما تفعله: ترتيب الأسطر بموضعها في الصورة، نزع أرقام الجلوس والدرجات
 * والفواصل وحدود الجدول، رفض عناوين السجل (اسم الطالب/تقييم أسبوعي/كراس
 * واجب/مواظبة وسلوك/مجموع...) والأسطر الرقمية، وتنبيهات مراجعة للباقي.
 *
 * ما لا تفعله عمدًا: لا تصحيح إملائي تخميني، لا عكس ترتيب الحروف، لا حذف
 * بالثقة، لا حذف أسماء مكررة (طالبان بنفس الاسم حالة مشروعة يميزها رقم
 * الجلوس). الخط اليدوي خارج النطاق أصلًا (انظر [OcrEngine]).
 */
object NameLineParser {

    /** عتبة تنبيه الثقة المنخفضة (0..100). تنبيه فقط، لا حذف. */
    const val LOW_CONFIDENCE_THRESHOLD: Float = 60f

    /** عبارات عنوان قوية بصورتها المطبّعة: وجودها في السطر = عنوان سجل. */
    private val headerPhrases = listOf(
        "اسم الطالب", "اسماء الطلاب", "رقم الجلوس", "تقييم اسبوعي",
        "كراس الواجب", "مواظبه وسلوك", "سجل رصد", "اعمال السنه",
        "كشف رصد", "رصد الدرجات", "النهايه العظمي", "الماده الدراسيه"
    )

    /** كلمات عنوان بصورتها المطبّعة: سطر كل كلماته منها = عنوان. */
    private val headerWords = setOf(
        "م", "مسلسل", "الاسم", "اسم", "الطالب", "الطلاب", "رقم", "الجلوس",
        "الاسبوع", "اسبوع", "الاسبوعي", "اسبوعي", "التقييم", "تقييم",
        "الواجب", "كراس", "الكراس", "مواظبه", "المواظبه", "السلوك",
        "سلوك", "المجموع", "مجموع", "الدرجه", "درجه", "الدرجات", "درجات",
        "الفصل", "فصل", "الماده", "ماده", "العربيه", "عربيه", "اللغه", "لغه",
        "سجل", "كشف",
        "الحضور", "الغياب", "غياب", "التاريخ", "الشهر", "العام", "الدراسي",
        "الترم", "الاول", "الثاني", "النهايه", "العظمي", "اعمال", "السنه",
        "المعلم", "المدرسه", "الاداره", "المحافظه", "توقيع", "ملاحظات"
    )

    private val whitespace = Regex("""\s+""")
    private val leadingSeat = Regex("""^(\d{1,3})\s*[.\-):|]?\s+(.+)""")
    private val gluedLeadingSeat = Regex("""^(\d{1,3})([^\d\s].*)""")
    private val trailingSeat = Regex("""^(.+?)\s*[.\-(:|]?\s*(\d{1,3})""")
    private val numericToken = Regex("""^\d+(?:[.,/]\d+)*""")

    /** تحليل نتيجة محرك كاملة. الأسطر ذات الحدود تُرتب بموضعها الرأسي في الصورة. */
    fun parse(result: OcrResult): NameParseResult {
        val indexed = result.lines.withIndex().toList()
        val ordered = if (indexed.all { it.value.bounds != null }) {
            indexed.sortedWith(
                compareBy<IndexedValue<OcrLine>> { it.value.bounds!!.top }
                    .thenBy { it.value.bounds!!.left }
            )
        } else {
            indexed
        }
        return parseLines(ordered.map { it.index to it.value })
    }

    /** تحليل نص خام متعدد الأسطر (لصق يدوي أو محرك بلا أسطر/ثقة). */
    fun parseText(rawText: String): NameParseResult =
        parseLines(rawText.lines().withIndex().map { it.index to OcrLine(it.value) })

    private fun parseLines(lines: List<Pair<Int, OcrLine>>): NameParseResult {
        val suggestions = mutableListOf<NameSuggestion>()
        val rejected = mutableListOf<RejectedLine>()
        val seenNormalized = mutableSetOf<String>()
        var previousSeat: Int? = null

        for ((sourceIndex, line) in lines) {
            val raw = line.text
            val cleaned = cleanLine(raw)
            if (cleaned.isEmpty()) {
                // سطر لاتيني صرف يفرغ بالتنظيف لكن سببه الحقيقي غياب العربية.
                val reason = if (raw.any { it.isLetter() }) {
                    RejectReason.NO_ARABIC
                } else {
                    RejectReason.EMPTY
                }
                rejected += RejectedLine(raw, sourceIndex, reason)
                continue
            }
            if (cleaned.none { it.isArabicLetter() }) {
                val reason = if (cleaned.any { it.isDigit() }) {
                    RejectReason.NUMBERS_ONLY
                } else {
                    RejectReason.NO_ARABIC
                }
                rejected += RejectedLine(raw, sourceIndex, reason)
                continue
            }

            // نزع رقم الجلوس من الطرفين قبل فحص العنوان والأسماء.
            var seatHint: Int? = null
            var body = cleaned
            leadingSeat.matchEntire(body)?.let { m ->
                seatHint = m.groupValues[1].toIntOrNull()
                body = m.groupValues[2].trim()
            } ?: gluedLeadingSeat.matchEntire(body)?.let { m ->
                // رقم ملتصق بالاسم «12أحمد»: يُقبل فقط إن تبقى نص عربي واضح.
                if (m.groupValues[2].count { it.isArabicLetter() } >= 3) {
                    seatHint = m.groupValues[1].toIntOrNull()
                    body = m.groupValues[2].trim()
                }
            }
            if (seatHint == null) {
                trailingSeat.matchEntire(body)?.let { m ->
                    if (m.groupValues[1].any { it.isArabicLetter() }) {
                        seatHint = m.groupValues[2].toIntOrNull()
                        body = m.groupValues[1].trim()
                    }
                }
            }

            // حذف كلمات رقمية داخلية (درجات تسربت من أعمدة مجاورة).
            val tokens = body.split(whitespace).filter { it.isNotEmpty() }
            val nameTokens = tokens.filterNot { numericToken.matches(it) }
            if (nameTokens.isEmpty()) {
                rejected += RejectedLine(raw, sourceIndex, RejectReason.NUMBERS_ONLY)
                continue
            }
            val name = nameTokens.joinToString(" ")

            if (isHeader(name)) {
                rejected += RejectedLine(raw, sourceIndex, RejectReason.HEADER)
                continue
            }
            val arabicLetters = name.count { it.isArabicLetter() }
            if (arabicLetters < 3 || nameTokens.none { t -> t.count { it.isArabicLetter() } >= 2 }) {
                rejected += RejectedLine(raw, sourceIndex, RejectReason.TOO_SHORT)
                continue
            }

            val warnings = mutableSetOf<NameWarning>()
            if (line.confidence != null && line.confidence < LOW_CONFIDENCE_THRESHOLD) {
                warnings += NameWarning.LOW_CONFIDENCE
            }
            if (nameTokens.size == 1) warnings += NameWarning.SINGLE_WORD
            if (nameTokens.size > 5) warnings += NameWarning.LONG_LINE
            if (raw.any { it in 'a'..'z' || it in 'A'..'Z' }) {
                warnings += NameWarning.CONTAINS_FOREIGN_CHARS
            }
            val normalized = ArabicText.normalize(name)
            if (!seenNormalized.add(normalized)) warnings += NameWarning.DUPLICATE
            if (seatHint != null && previousSeat != null && seatHint != previousSeat!! + 1) {
                warnings += NameWarning.SEAT_SEQUENCE_BREAK
            }
            if (seatHint != null) previousSeat = seatHint

            suggestions += NameSuggestion(
                text = name,
                confidence = line.confidence,
                sourceLineIndex = sourceIndex,
                seatNumberHint = seatHint,
                warnings = warnings
            )
        }
        return NameParseResult(suggestions, rejected)
    }

    private fun isHeader(name: String): Boolean {
        val normalized = ArabicText.normalize(name)
        if (normalized.isEmpty()) return true
        if (headerPhrases.any { normalized.contains(it) }) return true
        val tokens = normalized.split(' ').filter { it.isNotEmpty() }
        return tokens.isNotEmpty() && tokens.all { it in headerWords }
    }

    /**
     * تنظيف سطر واحد: أرقام هندية/فارسية ← لاتينية، حذف التشكيل والتطويل
     * وعلامات الاتجاه وحدود الجدول والحروف اللاتينية، مع إبقاء الحروف
     * العربية كما هي للعرض.
     */
    private fun cleanLine(raw: String): String {
        val digitsFixed = ArabicText.normalizeDigits(raw)
        val sb = StringBuilder(digitsFixed.length)
        for (c in digitsFixed) {
            when {
                c in '\u0610'..'\u061A' || c in '\u064B'..'\u065F' || c == '\u0670' -> Unit // تشكيل
                c == '\u0640' -> Unit // تطويل
                c == '\u200E' || c == '\u200F' || c == '\u202A' || c == '\u202B' ||
                    c == '\u202C' || c == '\u202D' || c == '\u202E' || c == '\uFEFF' -> Unit // اتجاه
                c.isArabicLetter() || c.isDigit() -> sb.append(c)
                c == '.' || c == ',' || c == '/' || c == '-' || c == ':' ||
                    c == '(' || c == ')' -> sb.append(c)
                else -> sb.append(' ')
            }
        }
        var s = sb.toString().replace(whitespace, " ").trim()
        // فواصل طرفية من حدود الجدول/الترقيم.
        s = s.trim(' ', '.', ',', '-', ':', '(', ')', '|')
        return s
    }

    private fun Char.isArabicLetter(): Boolean =
        this in '\u0621'..'\u064A' || this in '\u0671'..'\u06D3' ||
            this in '\uFB50'..'\uFDFF' || this in '\uFE70'..'\uFEFC'
}
