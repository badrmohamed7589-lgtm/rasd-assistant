package com.rasd.assistant.domain

enum class ActionKind { RECORD, RECORD_ABSENCE, EDIT, DELETE, RETRIEVE, AVERAGE }

/** هدف تعديل/مسح: درجة محددة بطالب وأسبوع، أو آخر درجة مُدخلة. */
sealed class Target {
    data class Specific(val student: Student?, val rawName: String, val week: Int) : Target()
    object Last : Target()
}

/** قيمة جديدة في تعديل/تصحيح. */
sealed class EditValue {
    /**
     * درجة جديدة. [component] خانة بعينها (تقييم/واجب/مواظبة) إن ذُكرت،
     * وnull = مجموع الأسبوع كله (رصد مجموع صريح بلا خانات).
     * تعديل عدة خانات معًا يصل في [ParseResult.Edit.components] /
     * [ParseResult.Correction.components] وقيمة Score حينها مجموع المذكور.
     */
    data class Score(val value: Double, val component: GradeComponent? = null) : EditValue()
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
        val weekAssumed: Boolean, val value: Double, val matchKind: MatchKind,
        /**
         * الخانات المذكورة في الأمر (واحدة أو أكثر) إن رُصدت خانات،
         * و[value] مجموعها. null = رصد مجموع الأسبوع كله بلا خانات.
         * الخانات غير المذكورة لا تُمسّ عند التنفيذ (دمج، لا تصفير).
         */
        val components: ComponentScores? = null
    ) : ParseResult()

    data class RecordAbsence(
        val student: Student?, val rawName: String, val week: Int,
        val weekAssumed: Boolean, val matchKind: MatchKind
    ) : ParseResult()

    data class Retrieve(
        val student: Student?, val rawName: String, val week: Int?,
        val matchKind: MatchKind,
        /** خانة بعينها مطلوب عرضها، أو null لعرض الأسبوع كله بخاناته ومجموعه. */
        val component: GradeComponent? = null
    ) : ParseResult()

    data class AverageQuery(
        val student: Student?, val rawName: String, val matchKind: MatchKind
    ) : ParseResult()

    data class Edit(
        val target: Target, val newValue: EditValue, val matchKind: MatchKind = MatchKind.EXACT,
        /**
         * خانة بعينها يخصها التعديل عند مسحها ([EditValue.Cleared] مع خانة =
         * مسح تلك الخانة فقط وإبقاء باقي الأسبوع). في درجة خانة واحدة
         * الخانة داخل [EditValue.Score.component] أيضًا.
         */
        val component: GradeComponent? = null,
        /** عدة خانات معدّلة معًا؛ [newValue] حينها Score بمجموع المذكور. */
        val components: ComponentScores? = null
    ) : ParseResult()

    data class Delete(
        val target: Target, val matchKind: MatchKind = MatchKind.EXACT,
        /** مسح خانة بعينها فقط، أو null لمسح درجة الأسبوع كلها (ناعمًا للسلة). */
        val component: GradeComponent? = null
    ) : ParseResult()

    object Undo : ParseResult()
    object Confirm : ParseResult()
    object Reject : ParseResult()

    /**
     * تصحيح أثناء التأكيد: «لأ الدرجة تمنتاشر» أو «لأ الواجب تمانية»
     * أو «لأ تقييم 15 واجب 10 مواظبة 10» ([components] حينها).
     */
    data class Correction(
        val newValue: EditValue,
        val component: GradeComponent? = null,
        val components: ComponentScores? = null
    ) : ParseResult()

    /** أسبوع ناقص في تعديل/مسح (أو تسجيل بلا أسبوع حالي): سؤال، لا افتراض. */
    data class NeedWeek(
        val action: ActionKind, val student: Student?, val rawName: String
    ) : ParseResult()

    data class NeedStudent(val action: ActionKind) : ParseResult()

    data class NeedGrade(
        val action: ActionKind, val student: Student?, val rawName: String, val week: Int?,
        /** الخانة المذكورة بلا قيمة («سجل أحمد أسبوع 5 واجب»)، أو null للمجموع. */
        val component: GradeComponent? = null
    ) : ParseResult()

    /** مسح جماعي/مسح طالب بالصوت: محظور دائمًا، مهما كانت الصياغة. */
    data class MassDeleteBlocked(val reason: String) : ParseResult()

    data class Ambiguous(val rawName: String, val candidates: List<Student>) : ParseResult()
    data class NotFound(val rawName: String) : ParseResult()
    data class InvalidWeek(val week: Int) : ParseResult()
    data class InvalidGrade(
        val value: Double, val reason: GradeInvalidReason,
        /** الخانة التي تجاوزت حدها (20/10/10) إن كان الخطأ في خانة، وإلا null للمجموع. */
        val component: GradeComponent? = null
    ) : ParseResult()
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
 * - الخانات الثلاث (تقييم 20/واجب 10/مواظبة 10) تُذكر باسمها ثم قيمتها،
 *   منفصلة أو مجمعة: «أحمد أسبوع 5 تقييم 15 واجب 10 مواظبة 10».
 *   كل خانة تُتحقق ضد حدها وخطوة 0.5، والمجموع تلقائي. تعديل/مسح خانة
 *   بعينها بصيغة «عدل/امسح واجب أحمد أسبوع 5»، والغياب والتراجع كما هما
 *   للأسبوع كله. مجموع وخانات في أمر واحد التباس يُرفض.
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
    /** كلمات الخانات بعد التطبيع (ة←ه): كل صورة تنتمي لخانتها. */
    private val componentKeywords: Map<String, GradeComponent> = mapOf(
        "تقييم" to GradeComponent.ASSESSMENT, "التقييم" to GradeComponent.ASSESSMENT,
        "تقيم" to GradeComponent.ASSESSMENT, "التقيم" to GradeComponent.ASSESSMENT,
        "واجب" to GradeComponent.HOMEWORK, "الواجب" to GradeComponent.HOMEWORK,
        "كراس" to GradeComponent.HOMEWORK, "الكراس" to GradeComponent.HOMEWORK,
        "كراسه" to GradeComponent.HOMEWORK, "الكراسه" to GradeComponent.HOMEWORK,
        "مواظبه" to GradeComponent.ATTENDANCE, "المواظبه" to GradeComponent.ATTENDANCE,
        "سلوك" to GradeComponent.ATTENDANCE, "السلوك" to GradeComponent.ATTENDANCE
    )

    /** كلمات تتبع اسم الخانة قبل قيمتها: «التقييم الأسبوعي 15»، «كراس الواجب 10». */
    private val componentFillers = setOf("الاسبوعي", "اسبوعي", "درجه", "درجته", "درجتها")

    private val keywords = setOf(
        "درجه", "درجته", "درجتها", "الدرجه", "الاسبوع", "اسبوع", "في", "من", "الي",
        "كام", "متوسط", "متوسطه", "متوسطها", "اخر", "حاجه", "عمليه", "و",
        "مجموع", "المجموع", "مجموعه", "مجموعها"
    ) + componentKeywords.keys + componentFillers + deleteVerbs + deleteLastVerbs + editVerbs + editLastVerbs + recordVerbs +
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


    /**
     * نتيجة استخراج الخانات من الأمر: «تقييم 15 واجب 10 مواظبة 10».
     * [scores] الخانات ذات القيم الصالحة، [mentioned] كل خانة ذُكرت،
     * [missingValue] أول خانة ذُكرت بلا قيمة، [duplicate] خانة مكررة
     * بقيمتين (التباس يُرفض)، [invalid] أول قيمة خارج حد خانتها/خطوتها.
     */
    private data class ComponentParse(
        val scores: ComponentScores?,
        val mentioned: Set<GradeComponent>,
        val missingValue: GradeComponent?,
        val duplicate: Boolean,
        val invalid: ParseResult.InvalidGrade?,
        val consumed: Set<Int>
    ) {
        val single: GradeComponent? get() = mentioned.singleOrNull()
    }

    /** خانة كلمة، مع واو العطف الملتصقة: «وواجب» و«ومواظبة» و«وسلوك». */
    private fun componentOf(token: String): GradeComponent? =
        componentKeywords[token]
            ?: if (token.length > 1 && token.startsWith("و")) {
                componentKeywords[token.drop(1)]
            } else null

    /**
     * استخراج خانات الأمر وقيمها. الصيغة: اسم الخانة ثم قيمتها مباشرة
     * (رقم/كلمة/«مفيش»=صفر/«لـ8» في التعديل)، ويجوز بينهما وصف الخانة
     * («التقييم الأسبوعي 15»، «كراس الواجب 10»، «مواظبة وسلوك 10»).
     * القيمة تُتحقق ضد حد خانتها (20/10/10) وخطوة 0.5 فورًا.
     */
    private fun parseComponents(tokens: List<String>): ComponentParse {
        var scores = ComponentScores.EMPTY
        var anyValue = false
        val mentioned = linkedSetOf<GradeComponent>()
        var missingValue: GradeComponent? = null
        var duplicate = false
        var invalid: ParseResult.InvalidGrade? = null
        val consumed = mutableSetOf<Int>()
        var i = 0
        while (i < tokens.size) {
            val component = componentOf(tokens[i])
            if (component == null) {
                i++
                continue
            }
            mentioned += component
            consumed += i
            var j = i + 1
            while (j < tokens.size &&
                (componentOf(tokens[j]) == component || tokens[j] in componentFillers)
            ) {
                consumed += j
                j++
            }
            var value: Double? = null
            var valueEnd = j
            when {
                j < tokens.size && tokens[j] in zeroContextWords -> {
                    value = 0.0
                    valueEnd = j + 1
                }
                j < tokens.size && (tokens[j] == "ل" || tokens[j] == "الي") ->
                    ArabicNumbers.parsePhrase(tokens, j + 1)?.let {
                        value = it.value
                        valueEnd = j + 1 + it.consumed
                    }
                j < tokens.size && tokens[j].length > 1 && tokens[j].startsWith("ل") &&
                    ArabicNumbers.isNumberToken(tokens[j].drop(1)) ->
                    ArabicNumbers.parsePhrase(listOf(tokens[j].drop(1)), 0)?.let {
                        value = it.value
                        valueEnd = j + 1
                    }
                else -> ArabicNumbers.parsePhrase(tokens, j)?.let {
                    value = it.value
                    valueEnd = j + it.consumed
                }
            }
            if (value == null) {
                if (missingValue == null) missingValue = component
                i = j
                continue
            }
            for (k in j until valueEnd) consumed += k
            if (scores[component] != null) {
                duplicate = true
            } else {
                val validation = validateComponent(value, component)
                if (validation is GradeValidation.Invalid) {
                    if (invalid == null) {
                        invalid = ParseResult.InvalidGrade(
                            validation.value, validation.reason, component
                        )
                    }
                } else {
                    scores = scores.with(component, value)
                    anyValue = true
                }
            }
            i = valueEnd
        }
        return ComponentParse(
            scores = if (anyValue) scores else null,
            mentioned = mentioned,
            missingValue = missingValue,
            duplicate = duplicate,
            invalid = invalid,
            consumed = consumed
        )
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
        val components = parseComponents(tokens)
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
            return ParseResult.Ambiguous(heuristicName(tokens, weekInfo, components.consumed), nameMatch.candidates)
        }

        val found = nameMatch as? NameMatchResult.Found
        val heuristic = if (found == null) heuristicName(tokens, weekInfo, components.consumed) else ""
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
            (hasDeleteVerb && "اخر" in tokens && components.mentioned.isNotEmpty()) ||
            (hasDeleteVerb && tokens.any { it in absenceWords } && heuristic.isEmpty())
        val actionPresent = hasDeleteVerb ||
            tokens.any {
                it in editVerbs || it in recordVerbs || it in retrieveVerbs ||
                    it in absenceWords || it.startsWith("متوسط")
            } || "كام" in tokens || weekInfo.present ||
            components.mentioned.isNotEmpty() ||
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

        // رقم خارج الخانات والأسبوع والاسم مع أمر خانات = مجموع وخانات معًا،
        // وهو التباس («تقييم 15 مجموع 35») يُرفض بدل تجاهل أحد الرقمين.
        fun hasExtraNumber(): Boolean = tokens.indices.any { i ->
            i !in components.consumed &&
                !(weekInfo.present && i in weekInfo.start until weekInfo.endExclusive) &&
                !(nameRange != null && i in nameRange) &&
                ArabicNumbers.isNumberToken(tokens[i])
        }

        // خانة واحدة مذكورة وقيمتها بعيدة عنها: «عدل واجب أحمد الأسبوع 5 لـ6»
        // أو «سجل واجب أحمد الأسبوع 5 تمانية». الرقم الوحيد الباقي قيمتها،
        // وتُتحقق ضد حد خانتها. يرجع (الخانات، خطأ التحقق) وأحدهما فقط حاضر.
        fun singleComponentFallback(): Pair<ComponentScores?, ParseResult.InvalidGrade?> {
            val component = components.single ?: return null to null
            if (components.scores != null) return components.scores to null
            val value = gradeValue() ?: return null to null
            val validation = validateComponent(value, component)
            return if (validation is GradeValidation.Invalid) {
                null to ParseResult.InvalidGrade(
                    validation.value, validation.reason, component
                )
            } else {
                ComponentScores.of(component, value) to null
            }
        }

        // 6) مسح / شيل الغياب / مسح خانة بعينها
        if (hasDeleteVerb) {
            // مسح عدة خانات بأمر واحد ملتبس: خانة واحدة أو الأسبوع كله.
            if (components.mentioned.size > 1) return ParseResult.Unknown(text)
            if (tokens.any { it in deleteLastVerbs }) {
                return ParseResult.Delete(Target.Last, matchKind, components.single)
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
            if ("اخر" in tokens &&
                ("درجه" in tokens || "الدرجه" in tokens || components.mentioned.isNotEmpty())
            ) {
                return ParseResult.Delete(Target.Last, matchKind, components.single)
            }
            if (!hasStudent) {
                return if (context.students.isNotEmpty() && heuristic.isEmpty()) {
                    ParseResult.NeedStudent(ActionKind.DELETE)
                } else ParseResult.NotFound(heuristic)
            }
            if (weekInfo.week == null) {
                return ParseResult.NeedWeek(ActionKind.DELETE, student, rawName)
            }
            // «امسح واجب أحمد الأسبوع 5» خانة فقط، وبلا خانة الأسبوع كله.
            return ParseResult.Delete(
                Target.Specific(student, rawName, weekInfo.week), matchKind,
                components.single
            )
        }

        // 7) تعديل: مجموع، أو خانة بعينها، أو عدة خانات معًا
        val hasEditVerb = tokens.any { it in editVerbs || it in editLastVerbs || it == "خلي" }
        if (hasEditVerb) {
            if (components.duplicate) return ParseResult.Unknown(text)
            components.invalid?.let { return it }
            if (hasExtraNumber() &&
                (components.mentioned.size > 1 || components.scores != null)
            ) {
                return ParseResult.Unknown(text)
            }
            // غياب مع خانة ملتبس («خلي مواظبة أحمد غياب»): الغياب للأسبوع كله.
            if (tokens.any { it in absenceWords } && components.mentioned.isNotEmpty()) {
                return ParseResult.Unknown(text)
            }
            val (fallbackScores, fallbackInvalid) = singleComponentFallback()
            fallbackInvalid?.let { return it }
            val componentScores = components.scores ?: fallbackScores
            val newValue: EditValue? = when {
                tokens.any { it in absenceWords } -> EditValue.Absence
                componentScores != null && components.single != null ->
                    EditValue.Score(
                        componentScores[components.single!!]!!, components.single
                    )
                componentScores != null -> EditValue.Score(componentScores.total)
                // خانة مذكورة بلا قيمة: لا نلتقط رقمًا آخر من الأمر مكانها.
                components.mentioned.isNotEmpty() -> null
                else -> gradeValue()?.let { EditValue.Score(it) }
            }
            if (newValue is EditValue.Score && componentScores == null) {
                checkedScore(newValue.value)?.let { return it }
            }
            val editComponents = componentScores?.takeIf { components.mentioned.size > 1 }
            val refersToLast = tokens.any { it in editLastVerbs } && !hasStudent && weekInfo.week == null
            if (refersToLast) {
                return if (newValue == null) {
                    ParseResult.NeedGrade(
                        ActionKind.EDIT, null, "", null, components.missingValue
                    )
                } else ParseResult.Edit(
                    Target.Last, newValue, matchKind,
                    component = components.single, components = editComponents
                )
            }
            if (!hasStudent) return ParseResult.NeedStudent(ActionKind.EDIT)
            if (weekInfo.week == null) {
                return ParseResult.NeedWeek(ActionKind.EDIT, student, rawName)
            }
            if (newValue == null) {
                return ParseResult.NeedGrade(
                    ActionKind.EDIT, student, rawName, weekInfo.week,
                    components.missingValue
                )
            }
            return ParseResult.Edit(
                Target.Specific(student, rawName, weekInfo.week), newValue, matchKind,
                component = components.single, components = editComponents
            )
        }

        // 8) متوسط (للمجموع كله؛ متوسط خانة بعينها غير مدعوم صوتيًا)
        if (tokens.any { it.startsWith("متوسط") }) {
            if (components.mentioned.isNotEmpty()) return ParseResult.Unknown(text)
            if (!hasStudent) return ParseResult.NeedStudent(ActionKind.AVERAGE)
            return ParseResult.AverageQuery(student, rawName, matchKind)
        }

        val currentWeek = context.currentWeek?.takeIf { AllowedWeeks.isAllowed(it, context.allowedWeeks) }
        val effectiveWeek = weekInfo.week ?: currentWeek
        val weekAssumed = weekInfo.week == null && currentWeek != null

        // غياب مع خانة ملتبس: الغياب للأسبوع كله لا لخانة.
        if (tokens.any { it in absenceWords } && components.mentioned.isNotEmpty()) {
            return ParseResult.Unknown(text)
        }

        // 9) غياب (تسجيل): «أحمد غايب الأسبوع 5» / «سجل أحمد الأسبوع 5 غياب»
        if (tokens.any { it in absenceWords } && hasStudent) {
            if (effectiveWeek == null) {
                return ParseResult.NeedWeek(ActionKind.RECORD_ABSENCE, student, rawName)
            }
            return ParseResult.RecordAbsence(student, rawName, effectiveWeek, weekAssumed, matchKind)
        }

        // 10) تسجيل صريح: مجموع، أو خانة، أو الخانات مجمعة
        // «سجل أحمد الأسبوع 5 تقييم 15 واجب 10 مواظبة 10» مجموعها 35 تلقائيًا.
        if (tokens.any { it in recordVerbs }) {
            if (!hasStudent) {
                return if (context.students.isNotEmpty() && heuristic.isEmpty()) {
                    ParseResult.NeedStudent(ActionKind.RECORD)
                } else ParseResult.NotFound(heuristic)
            }
            if (components.mentioned.isNotEmpty()) {
                if (components.duplicate ||
                    (hasExtraNumber() &&
                        (components.mentioned.size > 1 || components.scores != null))
                ) {
                    return ParseResult.Unknown(text)
                }
                components.invalid?.let { return it }
                val (fallbackScores, fallbackInvalid) = singleComponentFallback()
                fallbackInvalid?.let { return it }
                val scores = components.scores ?: fallbackScores
                if (scores == null ||
                    (components.mentioned.size > 1 && components.missingValue != null)
                ) {
                    return ParseResult.NeedGrade(
                        ActionKind.RECORD, student, rawName, effectiveWeek,
                        components.missingValue
                    )
                }
                if (effectiveWeek == null) {
                    return ParseResult.NeedWeek(ActionKind.RECORD, student, rawName)
                }
                return ParseResult.Record(
                    student, rawName, effectiveWeek, weekAssumed, scores.total,
                    matchKind, components = scores
                )
            }
            val value = gradeValue()
                ?: return ParseResult.NeedGrade(ActionKind.RECORD, student, rawName, effectiveWeek)
            checkedScore(value)?.let { return it }
            if (effectiveWeek == null) {
                return ParseResult.NeedWeek(ActionKind.RECORD, student, rawName)
            }
            return ParseResult.Record(student, rawName, effectiveWeek, weekAssumed, value, matchKind)
        }

        // 11) استرجاع: «رجع درجة أحمد الأسبوع 5» / «واجب أحمد الأسبوع 5 كام؟»
        // خانة واحدة مذكورة تُعرض بعينها، وعدة خانات تعني الأسبوع كله.
        if (tokens.any { it in retrieveVerbs } || "كام" in tokens) {
            if (!hasStudent) return ParseResult.NeedStudent(ActionKind.RETRIEVE)
            return ParseResult.Retrieve(
                student, rawName, weekInfo.week, matchKind, components.single
            )
        }

        // 12) تسجيل ضمني بلا فعل: «أحمد الأسبوع 5 تمنتاشر» /
        // «أحمد الأسبوع 5 تقييم 15 واجب 10 مواظبة 10» / «أحمد واجب 8»
        if (hasStudent) {
            if (components.mentioned.isNotEmpty()) {
                if (components.duplicate ||
                    (hasExtraNumber() &&
                        (components.mentioned.size > 1 || components.scores != null))
                ) {
                    return ParseResult.Unknown(text)
                }
                components.invalid?.let { return it }
                val (fallbackScores, fallbackInvalid) = singleComponentFallback()
                fallbackInvalid?.let { return it }
                val scores = components.scores ?: fallbackScores
                if (scores == null ||
                    (components.mentioned.size > 1 && components.missingValue != null)
                ) {
                    return ParseResult.NeedGrade(
                        ActionKind.RECORD, student, rawName, effectiveWeek,
                        components.missingValue
                    )
                }
                if (effectiveWeek == null) {
                    return ParseResult.NeedWeek(ActionKind.RECORD, student, rawName)
                }
                return ParseResult.Record(
                    student, rawName, effectiveWeek, weekAssumed, scores.total,
                    matchKind, components = scores
                )
            }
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
            val restComponents = parseComponents(rest)
            if (rest.any { it in absenceWords }) {
                // غياب مع خانة ملتبس، فلا تصحيح يُفترض.
                return if (restComponents.mentioned.isEmpty()) {
                    ParseResult.Correction(EditValue.Absence)
                } else ParseResult.Unknown(tokens.joinToString(" "))
            }
            if (restComponents.mentioned.isNotEmpty()) {
                if (restComponents.duplicate || restComponents.missingValue != null) {
                    return ParseResult.Unknown(tokens.joinToString(" "))
                }
                restComponents.invalid?.let { return it }
                val scores = restComponents.scores
                    ?: return ParseResult.Unknown(tokens.joinToString(" "))
                val single = restComponents.single
                return if (single != null) {
                    ParseResult.Correction(
                        EditValue.Score(scores[single]!!, single), component = single
                    )
                } else {
                    ParseResult.Correction(
                        EditValue.Score(scores.total), components = scores
                    )
                }
            }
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
        // أما «امسح واجب أحمد» فخانة محددة ناقصها الأسبوع: سؤال لا حظر.
        if (nameMatch is NameMatchResult.Found &&
            "درجه" !in tokens && "الدرجه" !in tokens && "درجات" !in tokens &&
            tokens.none { it in absenceWords } && weekInfo.week == null &&
            tokens.none { it in componentKeywords || componentOf(it) != null } &&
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
    private fun heuristicName(
        tokens: List<String>,
        weekInfo: WeekInfo,
        consumed: Set<Int> = emptySet()
    ): String {
        val kept = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                i in consumed -> i++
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
