package com.rasd.assistant.domain

import kotlin.math.abs

/** طالب في كشف الفصل. ترتيب الإملاء = ترتيب الكشف/رقم الجلوس، فيُحفظ [seatNumber]. */
data class Student(
    val id: String,
    val name: String,
    val aliases: List<String> = emptyList(),
    val seatNumber: Int? = null
)

/** إعدادات الفصل. النهاية العظمى افتراضيًا 40 وقابلة للضبط لكل فصل. */
data class ClassConfig(
    val name: String = "",
    val maxScore: Double = DEFAULT_MAX_SCORE
) {
    init {
        require(maxScore > 0.0) { "النهاية العظمى يجب أن تكون أكبر من صفر" }
    }

    companion object {
        const val DEFAULT_MAX_SCORE: Double = 40.0
        /** خطوة الدرجة الثابتة. */
        const val GRADE_STEP: Double = 0.5
    }
}

/**
 * حالة درجة أسبوع واحد لطالب:
 * - [Recorded]: مرصودة بقيمة.
 * - [Absent]: غياب، قيمته صفر مع علامة «غ».
 * - [Unrecorded]: غير مرصود، يُعرض «—».
 * - [Deleted]: ممسوح، يُعامل كغير مرصود تمامًا.
 */
sealed class GradeState {
    /** القيمة الداخلة في مجموع المتوسط (الغائب وغير المرصود والممسوح = صفر). */
    abstract val effectiveValue: Double

    /** هل الأسبوع «مرصود» فعلًا (درجة أو غياب)؟ يخص المتوسط الثانوي فقط. */
    abstract val isObserved: Boolean

    /** رمز العرض في الكشف. */
    abstract val displaySymbol: String

    data class Recorded(val value: Double) : GradeState() {
        override val effectiveValue: Double get() = value
        override val isObserved: Boolean get() = true
        override val displaySymbol: String get() = formatGrade(value)
    }

    object Absent : GradeState() {
        override val effectiveValue: Double get() = 0.0
        override val isObserved: Boolean get() = true
        override val displaySymbol: String get() = "غ"
    }

    object Unrecorded : GradeState() {
        override val effectiveValue: Double get() = 0.0
        override val isObserved: Boolean get() = false
        override val displaySymbol: String get() = "—"
    }

    object Deleted : GradeState() {
        override val effectiveValue: Double get() = 0.0
        override val isObserved: Boolean get() = false
        override val displaySymbol: String get() = "—"
    }
}

/** عرض الدرجة بلا كسور زائدة: 18.0 ← «18»، 18.5 ← «18.5». */
fun formatGrade(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

enum class GradeInvalidReason {
    OUT_OF_RANGE,
    NOT_HALF_STEP,
    NOT_A_NUMBER
}

sealed class GradeValidation {
    data class Valid(val value: Double) : GradeValidation()
    data class Invalid(val value: Double, val reason: GradeInvalidReason) : GradeValidation()
}

/**
 * التحقق من درجة: داخل [0, maxScore] وبخطوة 0.5.
 * خارج النطاق يُرفض كما هو، بلا قصّ (clamp) وبلا تقريب صامت.
 */
fun validateGrade(value: Double, maxScore: Double = ClassConfig.DEFAULT_MAX_SCORE): GradeValidation {
    if (value.isNaN() || value.isInfinite()) {
        return GradeValidation.Invalid(value, GradeInvalidReason.NOT_A_NUMBER)
    }
    if (value < 0.0 || value > maxScore) {
        return GradeValidation.Invalid(value, GradeInvalidReason.OUT_OF_RANGE)
    }
    val doubled = value / ClassConfig.GRADE_STEP
    if (abs(doubled - Math.round(doubled)) > 1e-9) {
        return GradeValidation.Invalid(value, GradeInvalidReason.NOT_HALF_STEP)
    }
    return GradeValidation.Valid(value)
}

fun isValidGrade(value: Double, maxScore: Double = ClassConfig.DEFAULT_MAX_SCORE): Boolean =
    validateGrade(value, maxScore) is GradeValidation.Valid

/**
 * خانات رصد الأسبوع الثلاث كما في سجل الرصد الورقي (قرار بدر 2027-01-01):
 * تقييم أسبوعي 20 + كراس واجب 10 + مواظبة وسلوك 10 = مجموع 40 تلقائي.
 * الحدود ثابتة بهذا التوزيع؛ [ClassConfig.maxScore] يبقى نهاية المجموع (40).
 */
enum class GradeComponent(
    val maxScore: Double,
    /** الاسم الكامل كما في السجل. */
    val arabicName: String,
    /** اسم قصير للأوامر والأعمدة الضيقة. */
    val shortName: String
) {
    ASSESSMENT(20.0, "تقييم أسبوعي", "تقييم"),
    HOMEWORK(10.0, "كراس واجب", "واجب"),
    ATTENDANCE(10.0, "مواظبة وسلوك", "مواظبة");

    companion object {
        /** نهاية مجموع الأسبوع: 20 + 10 + 10. */
        const val TOTAL_MAX_SCORE: Double = 40.0
    }
}

/**
 * درجات الخانات الثلاث لأسبوع واحد؛ null = خانة غير مرصودة بعد (—).
 * كل قيمة حاضرة داخل [0, نهاية خانتها] وبخطوة 0.5، ويُفرض ذلك عند البناء
 * فلا توجد خانة فاسدة في أي طبقة. [total] مجموع الخانات الحاضرة فقط:
 * رصد خانة واحدة يساهم بقيمتها في مجموع الأسبوع والمتوسط، والخانة
 * الغائبة بصفر فعليًا حتى تُرصد.
 */
data class ComponentScores(
    val assessment: Double? = null,
    val homework: Double? = null,
    val attendance: Double? = null
) {
    init {
        for (component in GradeComponent.entries) {
            val value = get(component) ?: continue
            require(validateComponent(value, component) is GradeValidation.Valid) {
                "درجة ${component.arabicName} غير صالحة: $value " +
                    "(الحد 0..${formatGrade(component.maxScore)} وبخطوة 0.5)"
            }
        }
    }

    operator fun get(component: GradeComponent): Double? = when (component) {
        GradeComponent.ASSESSMENT -> assessment
        GradeComponent.HOMEWORK -> homework
        GradeComponent.ATTENDANCE -> attendance
    }

    /** نسخة بضبط خانة واحدة (أو مسحها بـnull) دون مساس بالباقي. */
    fun with(component: GradeComponent, value: Double?): ComponentScores = when (component) {
        GradeComponent.ASSESSMENT -> copy(assessment = value)
        GradeComponent.HOMEWORK -> copy(homework = value)
        GradeComponent.ATTENDANCE -> copy(attendance = value)
    }

    /** دمج خانات مذكورة فوق الحالية: الحاضر في [other] يغلب، والغائب يبقي الحالي. */
    fun mergedWith(other: ComponentScores): ComponentScores = ComponentScores(
        assessment = other.assessment ?: assessment,
        homework = other.homework ?: homework,
        attendance = other.attendance ?: attendance
    )

    /** مجموع الخانات الحاضرة (المجموع التلقائي للأسبوع). */
    val total: Double get() = (assessment ?: 0.0) + (homework ?: 0.0) + (attendance ?: 0.0)

    val presentCount: Int
        get() = GradeComponent.entries.count { get(it) != null }

    val isEmpty: Boolean get() = presentCount == 0

    /** الخانات الثلاث مرصودة كلها. */
    val isComplete: Boolean get() = presentCount == GradeComponent.entries.size

    companion object {
        val EMPTY: ComponentScores = ComponentScores()

        fun of(component: GradeComponent, value: Double): ComponentScores =
            EMPTY.with(component, value)
    }
}

/**
 * حالة أسبوع كاملة بثلاث خانات، وهي النموذج الأساسي بعد الترقية:
 * - [components] خانات مرصودة (جزئيًا أو كليًا) ومجموعها تلقائي.
 * - [legacyTotal] مجموع قديم مرصود قبل الترقية بلا خانات: يبقى مجموعًا
 *   كما هو (علامته في القاعدة legacyTotalOnly) ولا يُوزَّع على الخانات
 *   تخمينًا أبدًا. لا يجتمع مع خانات حاضرة.
 * - [isAbsent] غياب الأسبوع كله (غ، صفر في المتوسط)، بلا خانات ولا مجموع.
 * - [isDeleted] ممسوح ناعمًا؛ قيمته محفوظة للسلة والاسترجاع.
 * - الكل فارغ وبلا غياب/مسح = غير مرصود (—).
 *
 * [toGradeState] جسر توافق للواجهات القديمة: يرجع المجموع كدرجة واحدة.
 */
data class WeekGrade(
    val components: ComponentScores = ComponentScores.EMPTY,
    val legacyTotal: Double? = null,
    val isAbsent: Boolean = false,
    val isDeleted: Boolean = false
) {
    init {
        require(legacyTotal == null || components.isEmpty) {
            "المجموع القديم بلا خانات لا يجتمع مع خانات مرصودة"
        }
        require(!isAbsent || (components.isEmpty && legacyTotal == null)) {
            "الغياب لا يجتمع مع خانات أو مجموع"
        }
        require(legacyTotal == null || (legacyTotal.isFinite() && legacyTotal >= 0.0)) {
            "مجموع قديم غير صالح: $legacyTotal"
        }
    }

    /** مجموع الأسبوع الفعلي الداخل في المتوسط (غياب/ممسوح/غير مرصود = صفر). */
    val effectiveValue: Double
        get() = when {
            isDeleted || isAbsent -> 0.0
            legacyTotal != null -> legacyTotal
            else -> components.total
        }

    /** هل الأسبوع مرصود فعلًا (خانة واحدة على الأقل، أو مجموع قديم، أو غياب)؟ */
    val isObserved: Boolean
        get() = !isDeleted && (isAbsent || legacyTotal != null || !components.isEmpty)

    /** مجموع قديم بلا خانات (من قبل الترقية أو رصد مجموع صريح). */
    val isLegacyTotalOnly: Boolean get() = legacyTotal != null

    /** رمز مجموع الأسبوع للعرض: الرقم، أو «غ»، أو «—». */
    val displaySymbol: String
        get() = when {
            isDeleted -> "—"
            isAbsent -> "غ"
            isObserved -> formatGrade(effectiveValue)
            else -> "—"
        }

    /** رمز خانة بعينها للعرض: الرقم، أو «غ» في الغياب، أو «—». */
    fun componentSymbol(component: GradeComponent): String = when {
        isDeleted -> "—"
        isAbsent -> "غ"
        else -> components[component]?.let { formatGrade(it) } ?: "—"
    }

    /** الحالة بالمجموع فقط، لتوافق الواجهات والمتوسط القائمين. */
    fun toGradeState(): GradeState = when {
        isDeleted -> GradeState.Deleted
        isAbsent -> GradeState.Absent
        isObserved -> GradeState.Recorded(effectiveValue)
        else -> GradeState.Unrecorded
    }

    companion object {
        val UNRECORDED: WeekGrade = WeekGrade()
        val ABSENT: WeekGrade = WeekGrade(isAbsent = true)

        /**
         * من حالة مجموع فقط: المرصود يصبح مجموعًا قديمًا بلا خانات
         * (لا توزيع تخميني على الخانات)، والباقي كما هو.
         */
        fun fromGradeState(state: GradeState): WeekGrade = when (state) {
            is GradeState.Recorded -> WeekGrade(legacyTotal = state.value)
            GradeState.Absent -> ABSENT
            GradeState.Unrecorded -> UNRECORDED
            GradeState.Deleted -> WeekGrade(isDeleted = true)
        }
    }
}

/** التحقق من درجة خانة بعينها: داخل [0, نهاية الخانة] وبخطوة 0.5، بلا قصّ. */
fun validateComponent(value: Double, component: GradeComponent): GradeValidation =
    validateGrade(value, component.maxScore)

fun isValidComponent(value: Double, component: GradeComponent): Boolean =
    validateComponent(value, component) is GradeValidation.Valid
