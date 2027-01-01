package com.rasd.assistant.domain

/**
 * نتيجة متوسط طالب.
 * [average] هو الرقم الأساسي: المجموع ÷ عدد الأسابيع المسموحة الحالي
 * (12 افتراضيًا؛ القائمة والمقسوم عليه نفسه قابلان للتعديل من الإعدادات،
 * والمقسوم الافتراضي يتبع عدد الأسابيع تلقائيًا)، والغائب/غير المرصود/الممسوح بصفر.
 * درجات أسابيع غير مسموحة حاليًا مستبعدة من المجموع والمتوسط لكنها محفوظة.
 * [observedAverage] رقم ثانوي منفصل: متوسط الأسابيع المرصودة فقط (درجة أو غياب)،
 * ويكون null إن لم يُرصد أي أسبوع بعد.
 */
data class AverageResult(
    val sum: Double,
    val average: Double,
    val observedAverage: Double?,
    val observedCount: Int,
    val recordedCount: Int,
    val absentCount: Int,
    val unrecordedCount: Int,
    val totalWeeks: Int = AllowedWeeks.COUNT,
    /** المقسوم عليه الفعلي: عدد الأسابيع أو قيمة يدوية من الإعدادات. */
    val divisor: Int = totalWeeks
)

object AverageCalculator {

    /**
     * حساب المتوسط من خريطة أسبوع ← حالة على قائمة الأسابيع المسموحة الحالية.
     * الأسابيع الغائبة من الخريطة = غير مرصودة، ودرجات أسابيع خارج القائمة
     * مستبعدة (محفوظة في القاعدة وتعود لو أُعيد الأسبوع).
     */
    fun compute(
        grades: Map<Int, GradeState>,
        weeks: List<Int> = AllowedWeeks.weeks,
        divisor: Int? = null
    ): AverageResult {
        require(weeks.isNotEmpty()) { "قائمة الأسابيع المسموحة فارغة" }
        require(divisor == null || divisor > 0) { "المقسوم عليه يجب أن يكون أكبر من صفر" }
        val states = weeks.map { grades[it] ?: GradeState.Unrecorded }
        return computeStates(states, weeks.size, divisor ?: weeks.size)
    }

    /**
     * نفس المتوسط من أسابيع بثلاث خانات: مجموع كل أسبوع (خاناته الحاضرة
     * أو مجموعه القديم بلا خانات) يدخل كما هو، والمقام عدد الأسابيع
     * المسموحة الحالي أو المقسوم اليدوي. الغياب صفر مرصود، والخانة
     * الغائبة داخل أسبوع مرصود جزئيًا صفر في مجموعه.
     */
    fun computeWeekGrades(
        grades: Map<Int, WeekGrade>,
        weeks: List<Int> = AllowedWeeks.weeks,
        divisor: Int? = null
    ): AverageResult = compute(
        grades.mapValues { (_, weekGrade) -> weekGrade.toGradeState() },
        weeks,
        divisor
    )

    /** حساب من قائمة مرتبة بترتيب الأسابيع المسموحة، طولها ≤ عددها. */
    fun computeList(
        statesInAllowedWeekOrder: List<GradeState>,
        totalWeeks: Int = AllowedWeeks.COUNT,
        divisor: Int? = null
    ): AverageResult {
        require(divisor == null || divisor > 0) { "المقسوم عليه يجب أن يكون أكبر من صفر" }
        require(totalWeeks > 0) { "عدد الأسابيع يجب أن يكون أكبر من صفر" }
        require(statesInAllowedWeekOrder.size <= totalWeeks) {
            "عدد الحالات أكبر من عدد الأسابيع المسموحة"
        }
        val padded = statesInAllowedWeekOrder +
            List(totalWeeks - statesInAllowedWeekOrder.size) { GradeState.Unrecorded }
        return computeStates(padded, totalWeeks, divisor ?: totalWeeks)
    }

    private fun computeStates(states: List<GradeState>, totalWeeks: Int, divisor: Int): AverageResult {
        val sum = states.sumOf { it.effectiveValue }
        val observed = states.filter { it.isObserved }
        return AverageResult(
            sum = sum,
            average = sum / divisor,
            observedAverage = if (observed.isEmpty()) null
            else observed.sumOf { it.effectiveValue } / observed.size,
            observedCount = observed.size,
            recordedCount = states.count { it is GradeState.Recorded },
            absentCount = states.count { it is GradeState.Absent },
            unrecordedCount = states.count { !it.isObserved },
            totalWeeks = totalWeeks,
            divisor = divisor
        )
    }
}

/**
 * طريقة تقريب عرض/نطق المتوسط (قرار بدر: «كله قابل للتعديل»).
 * التقريب للعرض والنطق فقط، ولا يغيّر القيمة المخزنة أو المحسوبة أبدًا.
 */
enum class AverageRounding {
    /** دقيق: منزلتان عشريتان كما هو. */
    EXACT,

    /** أقرب نصف درجة. */
    HALF,

    /** عدد صحيح. */
    INTEGER;

    companion object {
        fun fromName(name: String?): AverageRounding =
            entries.firstOrNull { it.name == name } ?: EXACT
    }
}

/** قيمة المتوسط بعد تقريب العرض/النطق، دون مساس بالأصل. */
fun roundedAverage(value: Double, rounding: AverageRounding): Double = when (rounding) {
    AverageRounding.EXACT -> value
    AverageRounding.HALF -> Math.round(value * 2) / 2.0
    AverageRounding.INTEGER -> Math.round(value).toDouble()
}

/**
 * تنسيق المتوسط للعرض: دقيق بمنزلتين، نص/صحيح بلا كسور زائدة.
 * [override] متوسط معدّل يدويًا إن وُجد يسبق المحسوب ويُميَّز بعلامة «*».
 */
fun formatAverage(
    computed: Double,
    rounding: AverageRounding = AverageRounding.EXACT,
    override: Double? = null
): String {
    val shown = roundedAverage(override ?: computed, rounding)
    val text = when (rounding) {
        AverageRounding.EXACT -> String.format(java.util.Locale.US, "%.2f", shown)
        AverageRounding.HALF, AverageRounding.INTEGER -> formatGrade(shown)
    }
    return if (override != null) "$text*" else text
}
