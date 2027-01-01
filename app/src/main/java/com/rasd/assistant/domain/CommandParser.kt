package com.rasd.assistant.domain

enum class ActionKind { RECORD, RECORD_ABSENCE, EDIT, DELETE, RETRIEVE, AVERAGE }

/** هدف تعديل/مسح: درجة محددة بطالب وأسبوع، أو آخر درجة مُدخلة. */
sealed class Target {
    data class Specific(val student: Student?, val rawName: String, val week: Int) : Target()
    object Last : Target()
}

/** قيمة جديدة في تعديل/تصحيح. */
sealed class EditValue {
    data class Score(val value: Double) : EditValue()
    object Absence : EditValue()
    /** إزالة الغياب/الدرجة فتصبح غير مرصودة (—) دون حذف الطالب أو درجاته الأخرى. */
    object Cleared : EditValue()
}

/**
 * نتيجة تحليل أمر صوتي. المحلل لا ينفّذ ولا يكتب؛ يرجع نية منظمة فقط،
 * والطبقات الأعلى تسأل/تؤكد/تنفّذ. الأسئلة (NeedWeek/Ambiguous...) نتائج
 * من الدرجة الأولى لا استثناءات، حتى لا يُفترض شيء نيابة عن المعلم.
 */
sealed class ParseResult {
    data class Record(
        val student: Student?, val rawName: String, val week: Int,
        val weekAssumed: Boolean, val value: Double, val matchKind: MatchKind
    ) : ParseResult()

    data class RecordAbsence(
        val student: Student?, val rawName: String, val week: Int,
        val weekAssumed: Boolean, val matchKind: MatchKind
    ) : ParseResult()

    data class Retrieve(
        val student: Student?, val rawName: String, val week: Int?,
        val matchKind: MatchKind
    ) : ParseResult()

    data class AverageQuery(
        val student: Student?, val rawName: String, val matchKind: MatchKind
    ) : ParseResult()

    data class Edit(
        val target: Target, val newValue: EditValue, val matchKind: MatchKind = MatchKind.EXACT
    ) : ParseResult()

    data class Delete(
        val target: Target, val matchKind: MatchKind = MatchKind.EXACT
    ) : ParseResult()

    object Undo : ParseResult()
    object Confirm : ParseResult()
    object Reject : ParseResult()

    /** تصحيح أثناء التأكيد: «لأ الدرجة تمنتاشر». */
    data class Correction(val newValue: EditValue) : ParseResult()

    /** أسبوع ناقص في تعديل/مسح (أو تسجيل بلا أسبوع حالي): سؤال، لا افتراض. */
    data class NeedWeek(
        val action: ActionKind, val student: Student?, val rawName: String
    ) : ParseResult()

    data class NeedStudent(val action: ActionKind) : ParseResult()

    data class NeedGrade(
        val action: ActionKind, val student: Student?, val rawName: String, val week: Int?
    ) : ParseResult()

    /** مسح جماعي/مسح طالب بالصوت: محظور دائمًا، مهما كانت الصياغة. */
    data class MassDeleteBlocked(val reason: String) : ParseResult()

    data class Ambiguous(val rawName: String, val candidates: List<Student>) : ParseResult()
    data class NotFound(val rawName: String) : ParseResult()
    data class InvalidWeek(val week: Int) : ParseResult()
    data class InvalidGrade(val value: Double, val reason: GradeInvalidReason) : ParseResult()
    data class Unknown(val text: String) : ParseResult()
}

/** سياق التحليل: طلاب الفصل الحالي، الأسبوع الحالي، النهاية العظمى، حالة التأكيد. */
data class ParserContext(
    val students: List<Student> = emptyList(),
    val currentWeek: Int? = null,
    val maxScore: Double = ClassConfig.DEFAULT_MAX_SCORE,
    val awaitingConfirmation: Boolean = false,
    /** الأسابيع المسموحة الحالية من الإعدادات (قابلة للتعديل). */
    val allowedWeeks: List<Int> = AllowedWeeks.weeks
)

/**
 * محلل أوامر عربي مصري بقواعد صارمة (لا نموذج لغوي، لا تخمين):
 * - نية المسح تتطلب فعل مسح صريح (امسح/احذف/شيل) ولا تُستنتج أبدًا.
 * - «مفيش» حسب النية: في تسجيل = صفر، وفي مسح لا تحوّل الأمر لدرجة صفر.
 * - التعديل/المسح: طالب+أسبوع صراحة أو مرجع آخر درجة؛ أسبوع ناقص = سؤال.
 * - التسجيل وحده يقبل غياب الأسبوع فيستخدم الأسبوع الحالي ويُعلَّم [ParseResult.Record.weekAssumed].
 * - أي التباس في الاسم = سؤال بأسماء مرشحة، خصوصًا في العمليات المدمرة.
 */
object CommandParser {

    private val deleteVerbs = setOf("امسح", "احذف", "شيل")
    private val deleteLastVerbs = setOf("امسحها", "احذفها", "شيلها")
    private val editVerbs = setOf("عدل", "غير", "صحح")
    private val editLastVerbs = setOf("خليها", "خليه")
    private val recordVerbs = setOf("سجل", "رصد", "حط", "اكتب", "دخل")
    private val retrieveVerbs = setOf("هات", "رجع", "اعرض", "شوف", "قولي", "جيب")
    private val confirmWords = setOf("ايوه", "ايوا", "تمام", "احفظ", "صح", "موافق", "اوكي")
    private val rejectWords = setOf("لا", "الغاء", "الغا", "بلاش")
    private val absenceWords = setOf("غياب", "الغياب", "غايب")
    private val zeroContextWords = setOf("مفيش", "شرطه", "داش")
    private val massMarkers = setOf(
        "كل", "جميع", "كله", "كلها", "كلهم", "الفصل", "الطلاب", "الطالبات", "الكل"
    )
    private val keywords = setOf(
        "درجه", "درجته", "درجتها", "الدرجه", "الاسبوع", "اسبوع", "في", "من", "الي",
        "كام", "متوسط", "متوسطه", "متوسطها", "اخر", "حاجه", "عمليه", "و"
    ) + deleteVerbs + deleteLastVerbs + editVerbs + editLastVerbs + recordVerbs +
        retrieveVerbs + absenceWords + zeroContextWords

    private val ordinals: Map<String, Int> = mapOf(
        "الاول" to 1, "اول" to 1, "التاني" to 2, "الثاني" to 2, "تاني" to 2,
        "التالت" to 3, "الثالث" to 3, "الرابع" to 4, "الخامس" to 5, "السادس" to 6,
        "السابع" to 7, "التامن" to 8, "الثامن" to 8, "التاسع" to 9, "العاشر" to 10,
        "الحداشر" to 11, "الاتناشر" to 12, "التلتاشر" to 13, "الاربعتاشر" to 14,
        "الخمستاشر" to 15
    )

    private data class WeekInfo(val week: Int?, val start: Int, val endExclusive: Int) {
        val present: Boolean get() = start >= 0
    }

    fun parse(text: String, context: ParserContext = ParserContext()): ParseResult {
        val tokens = ArabicText.tokens(text)
        if (tokens.isEmpty()) return ParseResult.Unknown(text)

        // 1) تأكيد / رفض / تصحيح أثناء التأكيد
        parseConfirmation(tokens, context)?.let { return it }

        // 2) تراجع: «تراجع» أو «رجع آخر حاجة» (أما «رجع درجة أحمد» فاسترجاع)
        if ("تراجع" in tokens ||
            (("رجع" in tokens || "الغي" in tokens) && "اخر" in tokens &&
                ("حاجه" in tokens || "عمليه" in tokens))
        ) {
            return ParseResult.Undo
        }

        val weekInfo = findWeek(tokens)
        val nameMatch = if (context.students.isEmpty()) NameMatchResult.NotFound
        else NameMatcher.match(tokens, context.students)

        val hasDeleteVerb = tokens.any { it in deleteVerbs || it in deleteLastVerbs }

        // 3) حظر المسح الجماعي قبل أي شيء آخر في أوامر المسح
        if (hasDeleteVerb) {
            massDeleteReason(tokens, weekInfo, nameMatch)?.let {
                return ParseResult.MassDeleteBlocked(it)
            }
        }

        // 4) أسبوع مذكور لكن غير مسموح (6، 12...) يُرفض صراحة
        if (weekInfo.week != null && !AllowedWeeks.isAllowed(weekInfo.week, context.allowedWeeks)) {
            return ParseResult.InvalidWeek(weekInfo.week)
        }

        // 5) التباس الاسم = سؤال دائمًا، بلا تخمين
        if (nameMatch is NameMatchResult.Ambiguous) {
            return ParseResult.Ambiguous(heuristicName(tokens, weekInfo), nameMatch.candidates)
        }

        val found = nameMatch as? NameMatchResult.Found
        val heuristic = if (found == null) heuristicName(tokens, weekInfo) else ""
        val student: Student? = found?.student
        val rawName: String = found?.student?.name ?: heuristic
        val matchKind: MatchKind = found?.kind ?: MatchKind.HEURISTIC
        // بلا قائمة طلاب نعتمد الاسم المستخرج نصيًا؛ وبقائمة، الاسم غير الموجود
        // لا يتحول لطالب وهمي بل يرجع NotFound (إلا أوامر آخر درجة التي لا تحتاج اسمًا).
        val hasStudent = found != null ||
            (context.students.isEmpty() && heuristic.isNotEmpty())
        val nameRange: IntRange? = found?.let { it.start until it.endExclusive }

        val lastTargetOnly = tokens.any { it in deleteLastVerbs } ||
            (tokens.any { it in editLastVerbs } && weekInfo.week == null) ||
            (hasDeleteVerb && "اخر" in tokens && ("درجه" in tokens || "الدرجه" in tokens)) ||
            (hasDeleteVerb && tokens.any { it in absenceWords } && heuristic.isEmpty())
        val actionPresent = hasDeleteVerb ||
            tokens.any {
                it in editVerbs || it in recordVerbs || it in retrieveVerbs ||
                    it in absenceWords || it.startsWith("متوسط")
            } || "كام" in tokens || weekInfo.present ||
            tokens.any { ArabicNumbers.isNumberToken(it) }
        if (context.students.isNotEmpty() && found == null &&
            heuristic.isNotEmpty() && !lastTargetOnly && actionPresent
        ) {
            return ParseResult.NotFound(heuristic)
        }

        fun gradeValue(): Double? =
            extractGradeValue(tokens, weekInfo, nameRange, heuristic)

        fun checkedScore(value: Double): ParseResult.InvalidGrade? {
            val v = validateGrade(value, context.maxScore)
            return if (v is GradeValidation.Invalid) ParseResult.InvalidGrade(v.value, v.reason) else null
        }

        // 6) مسح / شيل الغياب
        if (hasDeleteVerb) {
            if (tokens.any { it in deleteLastVerbs }) {
                return ParseResult.Delete(Target.Last, matchKind)
            }
            val removingAbsence = tokens.any { it in absenceWords } &&
                "درجه" !in tokens && "الدرجه" !in tokens
            if (removingAbsence) {
                return when {
                    hasStudent && weekInfo.week != null -> ParseResult.Edit(
                        Target.Specific(student, rawName, weekInfo.week),
                        EditValue.Cleared, matchKind
                    )
                    hasStudent -> ParseResult.NeedWeek(ActionKind.EDIT, student, rawName)
                    weekInfo.week != null -> ParseResult.NeedStudent(ActionKind.EDIT)
                    else -> ParseResult.Edit(Target.Last, EditValue.Cleared, matchKind)
                }
            }
            if ("اخر" in tokens && ("درجه" in tokens || "الدرجه" in tokens)) {
                return ParseResult.Delete(Target.Last, matchKind)
            }
            if (!hasStudent) {
                return if (context.students.isNotEmpty() && heuristic.isEmpty()) {
                    ParseResult.NeedStudent(ActionKind.DELETE)
                } else ParseResult.NotFound(heuristic)
            }
            if (weekInfo.week == null) {
                return ParseResult.NeedWeek(ActionKind.DELETE, student, rawName)
            }
            return ParseResult.Delete(
                Target.Specific(student, rawName, weekInfo.week), matchKind
            )
        }

        // 7) تعديل
        val hasEditVerb = tokens.any { it in editVerbs || it in editLastVerbs || it == "خلي" }
        if (hasEditVerb) {
            val newValue: EditValue? = when {
                tokens.any { it in absenceWords } -> EditValue.Absence
                else -> gradeValue()?.let { EditValue.Score(it) }
            }
            if (newValue is EditValue.Score) {
                checkedScore(newValue.value)?.let { return it }
            }
            val refersToLast = tokens.any { it in editLastVerbs } && !hasStudent && weekInfo.week == null
            if (refersToLast) {
                return if (newValue == null) {
                    ParseResult.NeedGrade(ActionKind.EDIT, null, "", null)
                } else ParseResult.Edit(Target.Last, newValue, matchKind)
            }
            if (!hasStudent) return ParseResult.NeedStudent(ActionKind.EDIT)
            if (weekInfo.week == null) {
                return ParseResult.NeedWeek(ActionKind.EDIT, student, rawName)
            }
            if (newValue == null) {
                return ParseResult.NeedGrade(ActionKind.EDIT, student, rawName, weekInfo.week)
            }
            return ParseResult.Edit(
                Target.Specific(student, rawName, weekInfo.week), newValue, matchKind
            )
        }

        // 8) متوسط
        if (tokens.any { it.startsWith("متوسط") }) {
            if (!hasStudent) return ParseResult.NeedStudent(ActionKind.AVERAGE)
            return ParseResult.AverageQuery(student, rawName, matchKind)
        }

        val currentWeek = context.currentWeek?.takeIf { AllowedWeeks.isAllowed(it, context.allowedWeeks) }
        val effectiveWeek = weekInfo.week ?: currentWeek
        val weekAssumed = weekInfo.week == null && currentWeek != null

        // 9) غياب (تسجيل): «أحمد غايب الأسبوع 5» / «سجل أحمد الأسبوع 5 غياب»
        if (tokens.any { it in absenceWords } && hasStudent) {
            if (effectiveWeek == null) {
                return ParseResult.NeedWeek(ActionKind.RECORD_ABSENCE, student, rawName)
            }
            return ParseResult.RecordAbsence(student, rawName, effectiveWeek, weekAssumed, matchKind)
        }

        // 10) تسجيل صريح
        if (tokens.any { it in recordVerbs }) {
            if (!hasStudent) {
                return if (context.students.isNotEmpty() && heuristic.isEmpty()) {
                    ParseResult.NeedStudent(ActionKind.RECORD)
                } else ParseResult.NotFound(heuristic)
            }
            val value = gradeValue()
                ?: return ParseResult.NeedGrade(ActionKind.RECORD, student, rawName, effectiveWeek)
            checkedScore(value)?.let { return it }
            if (effectiveWeek == null) {
                return ParseResult.NeedWeek(ActionKind.RECORD, student, rawName)
            }
            return ParseResult.Record(student, rawName, effectiveWeek, weekAssumed, value, matchKind)
        }

        // 11) استرجاع: «رجع درجة أحمد الأسبوع 5» / «درجة أحمد الأسبوع 5 كام؟»
        if (tokens.any { it in retrieveVerbs } || "كام" in tokens) {
            if (!hasStudent) return ParseResult.NeedStudent(ActionKind.RETRIEVE)
            return ParseResult.Retrieve(student, rawName, weekInfo.week, matchKind)
        }

        // 12) تسجيل ضمني بلا فعل: «أحمد الأسبوع 5 تمنتاشر» / «أحمد تمنتاشر»
        if (hasStudent) {
            val value = gradeValue()
            if (value != null) {
                checkedScore(value)?.let { return it }
                if (effectiveWeek == null) {
                    return ParseResult.NeedWeek(ActionKind.RECORD, student, rawName)
                }
                return ParseResult.Record(
                    student, rawName, effectiveWeek, weekAssumed, value, matchKind
                )
            }
        }

        return ParseResult.Unknown(text)
    }

    private fun parseConfirmation(tokens: List<String>, context: ParserContext): ParseResult? {
        // تصحيح: «لأ الدرجة تمنتاشر» / «لأ خليها 16» / «لأ الدرجة غياب»
        if (tokens.first() == "لا" && tokens.size > 1 &&
            tokens.none { it in rejectWords && it != "لا" }
        ) {
            val rest = tokens.drop(1)
            if (rest.any { it in absenceWords }) return ParseResult.Correction(EditValue.Absence)
            val value = extractGradeValue(rest, WeekInfo(null, -1, -1), null, "")
            if (value != null) {
                val v = validateGrade(value, context.maxScore)
                if (v is GradeValidation.Invalid) {
                    return ParseResult.InvalidGrade(v.value, v.reason)
                }
                return ParseResult.Correction(EditValue.Score(value))
            }
            return ParseResult.Reject
        }
        if (tokens.all { it in rejectWords }) return ParseResult.Reject
        if (tokens.all { it in confirmWords }) return ParseResult.Confirm
        if (tokens.first() == "احفظ" && tokens.size <= 3 &&
            tokens.none { ArabicNumbers.isNumberToken(it) }
        ) {
            return ParseResult.Confirm
        }
        return null
    }

    private fun massDeleteReason(
        tokens: List<String>,
        weekInfo: WeekInfo,
        nameMatch: NameMatchResult
    ): String? {
        if (tokens.any { it in massMarkers }) {
            return "المسح الجماعي بالصوت محظور"
        }
        // «امسح الطالب أحمد» = حذف طالب، لا درجة واحدة.
        // أما «امسح درجة الطالب أحمد الأسبوع 5» فمحددة وتُسمح.
        if (("الطالب" in tokens || "الطالبه" in tokens) &&
            "درجه" !in tokens && "الدرجه" !in tokens
        ) {
            return "حذف طالب بالصوت محظور"
        }
        // «امسح درجات أحمد» بلا أسبوع محدد = كل درجاته.
        if ("درجات" in tokens && weekInfo.week == null) {
            return "مسح درجات طالب كاملة بالصوت محظور"
        }
        // «امسح أحمد» بلا كلمة درجة وبلا أسبوع = حذف الطالب/درجاته.
        if (nameMatch is NameMatchResult.Found &&
            "درجه" !in tokens && "الدرجه" !in tokens && "درجات" !in tokens &&
            tokens.none { it in absenceWords } && weekInfo.week == null &&
            tokens.none { it in deleteLastVerbs }
        ) {
            return "مسح طالب أو درجاته بالصوت محظور"
        }
        return null
    }

    private fun findWeek(tokens: List<String>): WeekInfo {
        for ((index, token) in tokens.withIndex()) {
            val attached = when {
                token.startsWith("الاسبوع") && token.length > "الاسبوع".length ->
                    token.removePrefix("الاسبوع")
                token.startsWith("اسبوع") && token.length > "اسبوع".length ->
                    token.removePrefix("اسبوع")
                else -> null
            }
            if (attached != null) {
                val week = attached.toIntOrNull() ?: ordinals[attached]
                if (week != null) return WeekInfo(week, index, index + 1)
            }
            if (token == "الاسبوع" || token == "اسبوع") {
                val next = tokens.getOrNull(index + 1)
                    ?: return WeekInfo(null, index, index + 1)
                ordinals[next]?.let { return WeekInfo(it, index, index + 2) }
                val parsed = ArabicNumbers.parsePhrase(tokens, index + 1)
                if (parsed != null && parsed.value == parsed.value.toInt().toDouble()) {
                    return WeekInfo(parsed.value.toInt(), index, index + 1 + parsed.consumed)
                }
                return WeekInfo(null, index, index + 1)
            }
        }
        return WeekInfo(null, -1, -1)
    }

    /**
     * استخراج قيمة الدرجة من كلمات الأمر بعد استبعاد الأسبوع والاسم والكلمات المفتاحية.
     * «لـ16» و«إلى 16» و«ل16» تُفضَّل في التعديل («من 18 لـ16» تأخذ 16).
     * «مفيش/شرطة/داش» = صفر هنا فقط لأن الاستدعاء من سياق تسجيل/تعديل لا مسح.
     */
    private fun extractGradeValue(
        tokens: List<String>,
        weekInfo: WeekInfo,
        nameRange: IntRange?,
        heuristicName: String
    ): Double? {
        val excluded = BooleanArray(tokens.size)
        if (weekInfo.present) {
            for (i in weekInfo.start until minOf(weekInfo.endExclusive, tokens.size)) excluded[i] = true
        }
        nameRange?.forEach { if (it in tokens.indices) excluded[it] = true }
        if (heuristicName.isNotEmpty()) {
            val nameTokens = heuristicName.split(' ')
            for (i in tokens.indices) {
                if (tokens[i] in nameTokens && !ArabicNumbers.isNumberToken(tokens[i])) {
                    excluded[i] = true
                }
            }
        }

        // صيغة «لـ16» ملتصقة أو «ل/إلى + رقم»
        for (i in tokens.indices) {
            if (excluded[i]) continue
            val token = tokens[i]
            val attached = when {
                token.startsWith("ل") && token.length > 1 ->
                    ArabicNumbers.parsePhrase(listOf(token.removePrefix("ل")), 0)?.value
                else -> null
            }
            if (attached != null && ArabicNumbers.isNumberToken(token.removePrefix("ل"))) {
                return attached
            }
            if ((token == "ل" || token == "الي") && i + 1 < tokens.size && !excluded[i + 1]) {
                ArabicNumbers.parsePhrase(tokens, i + 1)?.let { return it.value }
            }
        }

        for (i in tokens.indices) {
            if (excluded[i]) continue
            val token = tokens[i]
            if (token in zeroContextWords) return 0.0
            if (token in keywords) continue
            ArabicNumbers.parsePhrase(tokens, i)?.let { return it.value }
        }
        return null
    }

    /** اسم تقريبي من بقايا الكلمات بعد حذف الأفعال والكلمات المفتاحية والأرقام والأسبوع. */
    private fun heuristicName(tokens: List<String>, weekInfo: WeekInfo): String {
        val kept = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                weekInfo.present && i in weekInfo.start until weekInfo.endExclusive -> i++
                token in keywords || token in massMarkers -> i++
                ArabicNumbers.isNumberToken(token) -> {
                    val parsed = ArabicNumbers.parsePhrase(tokens, i)
                    i += parsed?.consumed ?: 1
                }
                else -> {
                    kept += token
                    i++
                }
            }
        }
        return kept.joinToString(" ")
    }
}
