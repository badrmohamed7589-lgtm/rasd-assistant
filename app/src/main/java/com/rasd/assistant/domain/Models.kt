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
