package com.rasd.assistant.domain

import kotlin.math.floor

/**
 * أرقام عربية منطوقة/مكتوبة: تحليل ونطق.
 *
 * التحليل يقبل: أرقامًا لاتينية/هندية/فارسية (بعد التطبيع)، كلمات مصرية وفصحى
 * من صفر حتى تسعة وتسعين (الدرجة نفسها تُرفض لاحقًا إن تجاوزت النهاية العظمى،
 * فلا بد أن يُحلَّل «خمسة وأربعين» ليُرفض لا ليُجهل)، مركّبات «خمسة وعشرين»=25،
 * «تمنتاشر ونص»=18.5، «نص»=0.5، «18.5» و«18,5»، و«تمنتاشر فاصلة خمسة وعشرين»=18.25.
 * «تمنتاشر» كلمة واحدة لا تلتبس بـ«تمانية» لأن المطابقة على الكلمة كاملة.
 */
object ArabicNumbers {

    data class ParsedNumber(val value: Double, val consumed: Int)

    // الصور هنا مطبّعة (ة←ه، أ←ا...) لأن التحليل يعمل على كلمات مطبّعة.
    private val units: Map<String, Int> = mapOf(
        "صفر" to 0, "زيرو" to 0,
        "واحد" to 1, "واحده" to 1,
        "اتنين" to 2, "اثنين" to 2, "اثنان" to 2, "تنين" to 2,
        "تلاته" to 3, "ثلاثه" to 3, "تلات" to 3, "ثلاث" to 3,
        "اربعه" to 4, "اربع" to 4,
        "خمسه" to 5, "خمس" to 5,
        "سته" to 6, "ست" to 6,
        "سبعه" to 7, "سبع" to 7,
        "تمانيه" to 8, "ثمانيه" to 8, "تماني" to 8, "ثماني" to 8,
        "تسعه" to 9, "تسع" to 9,
        "عشره" to 10, "عشر" to 10
    )

    private val teenStarters: Map<String, Int> = mapOf(
        "احد" to 1, "اثنا" to 2, "اثني" to 2
    )

    private val teens: Map<String, Int> = mapOf(
        "حداشر" to 11, "اتناشر" to 12, "تلتاشر" to 13, "اربعتاشر" to 14,
        "خمستاشر" to 15, "ستاشر" to 16, "سبعتاشر" to 17,
        "تمنتاشر" to 18, "تمانتاشر" to 18, "تسعتاشر" to 19
    )

    private val tens: Map<String, Int> = mapOf(
        "عشرين" to 20, "عشرون" to 20,
        "تلاتين" to 30, "ثلاثين" to 30, "ثلاثون" to 30,
        "اربعين" to 40, "اربعون" to 40,
        "خمسين" to 50, "ستين" to 60, "سبعين" to 70,
        "تمانين" to 80, "ثمانين" to 80, "تسعين" to 90
    )

    private val hundreds: Map<String, Int> = mapOf(
        "ميه" to 100, "مايه" to 100, "مائه" to 100
    )

    private val digitToken = Regex("""-?\d+(\.\d+)?""")

    fun isNumberToken(token: String): Boolean {
        val t = token.removePrefix("و")
        return digitToken.matches(token) || token in units || token in teens ||
            token in tens || token in hundreds || token in teenStarters ||
            t in tens || token == "نص" || token == "ونص" || token == "ربع" || token == "وربع" ||
            token == "فاصله"
    }

    /** تحليل عبارة رقمية تبدأ عند [start] في كلمات مطبّعة، أو null إن لم تبدأ برقم. */
    fun parsePhrase(tokens: List<String>, start: Int = 0): ParsedNumber? {
        if (start >= tokens.size) return null
        val first = tokens[start]

        if (first == "سالب" || first == "ناقص") {
            val inner = parsePhrase(tokens, start + 1) ?: return null
            return ParsedNumber(-inner.value, inner.consumed + 1)
        }
        if (first == "نص") return ParsedNumber(0.5, 1)
        if (first == "ربع") return ParsedNumber(0.25, 1)

        val base: ParsedNumber = when {
            digitToken.matches(first) -> ParsedNumber(first.toDouble(), 1)
            else -> parseWordInteger(tokens, start) ?: return null
        }

        var value = base.value
        var consumed = base.consumed
        val nextIndex = start + consumed

        // «فاصلة» عشرية منطوقة: تمنتاشر فاصلة خمسة وعشرين = 18.25
        if (nextIndex < tokens.size && tokens[nextIndex] == "فاصله" && value == floor(value)) {
            val frac = parseFractionPart(tokens, nextIndex + 1)
            if (frac != null) {
                val sign = if (value < 0) -1.0 else 1.0
                value += sign * frac.value
                consumed += 1 + frac.consumed
                return ParsedNumber(value, consumed)
            }
        }

        // كسر ملحق: ونص / وربع (متصلًا أو منفصلًا)
        val suffix = fractionSuffix(tokens, nextIndex)
        if (suffix != null) {
            value += suffix.value
            consumed += suffix.consumed
        }
        return ParsedNumber(value, consumed)
    }

    /** تحليل نص كامل كرقم واحد؛ يجب أن يُستهلك النص كله. */
    fun parseText(text: String): Double? {
        val tokens = ArabicText.tokens(text)
        if (tokens.isEmpty()) return null
        val parsed = parsePhrase(tokens, 0) ?: return null
        return if (parsed.consumed == tokens.size) parsed.value else null
    }

    private fun parseWordInteger(tokens: List<String>, start: Int): ParsedNumber? {
        val first = tokens[start]
        val second = tokens.getOrNull(start + 1)
        val third = tokens.getOrNull(start + 2)

        // فصحى المراهقة: خمسة عشر / أحد عشر / اثنا عشر
        val teenUnit = units[first]?.takeIf { it in 1..9 } ?: teenStarters[first]
        if (teenUnit != null && (second == "عشر" || second == "عشره")) {
            return ParsedNumber((10 + teenUnit).toDouble(), 2)
        }

        // مركّب مصري: خمسة وعشرين / واحد وتلاتين (الواو متصلة أو منفصلة)
        val unit = units[first]?.takeIf { it in 1..9 }
        if (unit != null) {
            val attachedTen = second?.let { if (it.startsWith("و")) tens[it.removePrefix("و")] else null }
            if (attachedTen != null) return ParsedNumber((unit + attachedTen).toDouble(), 2)
            if (second == "و" && third != null && tens.containsKey(third)) {
                return ParsedNumber((unit + tens.getValue(third)).toDouble(), 3)
            }
        }

        // عشريات ثم آحاد: عشرين وخمسة
        val ten = tens[first]
        if (ten != null) {
            val attachedUnit = second?.let {
                if (it.startsWith("و")) units[it.removePrefix("و")]?.takeIf { u -> u in 1..9 } else null
            }
            if (attachedUnit != null) return ParsedNumber((ten + attachedUnit).toDouble(), 2)
            if (second == "و" && third != null) {
                val u = units[third]?.takeIf { it in 1..9 }
                if (u != null) return ParsedNumber((ten + u).toDouble(), 3)
            }
            return ParsedNumber(ten.toDouble(), 1)
        }

        teens[first]?.let { return ParsedNumber(it.toDouble(), 1) }
        hundreds[first]?.let { return ParsedNumber(it.toDouble(), 1) }
        units[first]?.let { return ParsedNumber(it.toDouble(), 1) }
        return null
    }

    private fun fractionSuffix(tokens: List<String>, index: Int): ParsedNumber? {
        val token = tokens.getOrNull(index) ?: return null
        return when (token) {
            "ونص" -> ParsedNumber(0.5, 1)
            "وربع" -> ParsedNumber(0.25, 1)
            "و" -> when (tokens.getOrNull(index + 1)) {
                "نص" -> ParsedNumber(0.5, 2)
                "ربع" -> ParsedNumber(0.25, 2)
                else -> null
            }
            else -> null
        }
    }

    /** الجزء بعد «فاصلة»: خانة واحدة = أعشار، خانتان = أجزاء من مئة. */
    private fun parseFractionPart(tokens: List<String>, start: Int): ParsedNumber? {
        val first = tokens.getOrNull(start) ?: return null
        if (digitToken.matches(first) && !first.contains('.') && !first.startsWith("-")) {
            val divisor = when (first.length) {
                1 -> 10.0
                2 -> 100.0
                else -> Math.pow(10.0, first.length.toDouble())
            }
            return ParsedNumber(first.toDouble() / divisor, 1)
        }
        // «فاصلة صفر خمسة» = 0.05: أرقام مفردة متتابعة تُقرأ خانة خانة
        val firstDigit = units[first]?.takeIf { it in 0..9 }
        val secondDigit = tokens.getOrNull(start + 1)?.let { units[it]?.takeIf { d -> d in 0..9 } }
        if (firstDigit != null && secondDigit != null && firstDigit == 0) {
            return ParsedNumber((firstDigit * 10 + secondDigit) / 100.0, 2)
        }
        val parsed = parsePhrase(tokens, start) ?: return null
        if (parsed.value < 0 || parsed.value != floor(parsed.value)) return null
        val divisor = if (parsed.value < 10) 10.0 else 100.0
        return ParsedNumber(parsed.value / divisor, parsed.consumed)
    }

    // ---------- النطق بالمصري ----------

    private val spokenSmall = listOf(
        "صفر", "واحد", "اتنين", "تلاتة", "أربعة", "خمسة", "ستة", "سبعة", "تمانية",
        "تسعة", "عشرة", "حداشر", "اتناشر", "تلتاشر", "أربعتاشر", "خمستاشر",
        "ستاشر", "سبعتاشر", "تمنتاشر", "تسعتاشر"
    )

    private val spokenTens = mapOf(
        20 to "عشرين", 30 to "تلاتين", 40 to "أربعين", 50 to "خمسين",
        60 to "ستين", 70 to "سبعين", 80 to "تمانين", 90 to "تسعين"
    )

    /** نطق عدد صحيح من 0 إلى 99 بالمصري: 25 ← «خمسة وعشرين». */
    fun speakInt(n: Int): String {
        require(n in 0..99) { "النطق يدعم من صفر إلى تسعة وتسعين: $n" }
        if (n < 20) return spokenSmall[n]
        val ten = (n / 10) * 10
        val unit = n % 10
        return if (unit == 0) spokenTens.getValue(ten)
        else "${spokenSmall[unit]} و${spokenTens.getValue(ten)}"
    }

    /**
     * نطق متوسط/درجة بدقة خانتين عشريتين (تقريب نصف لأعلى):
     * 18.25 ← «تمنتاشر فاصلة خمسة وعشرين»، 18.5 ← «تمنتاشر فاصلة خمسة»،
     * 18.05 ← «تمنتاشر فاصلة صفر خمسة»، 20.0 ← «عشرين».
     */
    fun speakAverage(value: Double): String {
        require(value.isFinite()) { "قيمة غير صالحة للنطق: $value" }
        if (value < 0) return "سالب " + speakAverage(-value)
        val hundredths = floor(value * 100.0 + 0.5).toLong()
        val intPart = (hundredths / 100).toInt()
        val frac = (hundredths % 100).toInt()
        val head = speakInt(intPart)
        return when {
            frac == 0 -> head
            frac % 10 == 0 -> "$head فاصلة ${speakInt(frac / 10)}"
            frac < 10 -> "$head فاصلة صفر ${speakInt(frac)}"
            else -> "$head فاصلة ${speakInt(frac)}"
        }
    }

    /** نطق درجة (نفس دقة المتوسط). */
    fun speakGrade(value: Double): String = speakAverage(value)
}
