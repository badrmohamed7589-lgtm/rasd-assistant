package com.rasd.assistant.data

import com.rasd.assistant.domain.ArabicText
import com.rasd.assistant.domain.ClassConfig
import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.WeekGrade
import com.rasd.assistant.domain.Student

/**
 * تحويلات Entity ↔ domain.
 * ملحوظة توافق: domain.Student.id نصي، بينما مفاتيح Room رقمية؛ التحويل هنا
 * id.toString() وبالعكس toLongOrNull()، وأي id غير رقمي يعني طالبًا غير محفوظ.
 */

/** فاصل الأسماء البديلة داخل aliasesJoined: حرف تحكم لا يظهر في اسم حقيقي. */
const val ALIAS_SEPARATOR: String = "\u001F"

fun joinAliases(aliases: List<String>): String =
    aliases.map { it.replace(ALIAS_SEPARATOR, " ").trim() }
        .filter { it.isNotEmpty() }
        .joinToString(ALIAS_SEPARATOR)

fun splitAliases(joined: String): List<String> =
    if (joined.isBlank()) emptyList()
    else joined.split(ALIAS_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }

fun StudentEntity.toDomain(): Student = Student(
    id = id.toString(),
    name = name,
    aliases = splitAliases(aliasesJoined),
    seatNumber = seatNumber
)

/**
 * بناء كيان طالب جديد (id = 0 ليولّده Room) من نموذج domain.
 * [seatNumber] الصريح يغلب ما في النموذج، والافتراضي 0 يعني «عيّنه المستودع».
 */
fun Student.toNewEntity(classId: Long, seatNumber: Int = this.seatNumber ?: 0): StudentEntity =
    StudentEntity(
        classId = classId,
        name = name.trim(),
        normalizedName = ArabicText.normalize(name),
        aliasesJoined = joinAliases(aliases),
        seatNumber = seatNumber,
        active = true
    )

fun ClassEntity.toClassConfig(): ClassConfig = ClassConfig(name = name, maxScore = maxScore)

/** خانات صف الدرجة كما هي مخزنة (null = خانة غير مرصودة). */
fun GradeEntity.componentScores(): ComponentScores = ComponentScores(
    assessment = assessmentScore,
    homework = homeworkScore,
    attendance = attendanceScore
)

/**
 * حالة الأسبوع الكاملة بثلاث خانات كما يراها domain:
 * - ممسوح: [WeekGrade.isDeleted] مع بقاء خاناته/مجموعه/غيابه للاسترجاع.
 * - غياب: [WeekGrade.isAbsent].
 * - خانات حاضرة: مجموعها هو [GradeEntity.value] المخزن.
 * - قيمة بلا أي خانة: مجموع قديم بلا خانات ([WeekGrade.legacyTotal])،
 *   سواء ضبطت العلامة أم لا (دفاعيًا لصفوف كتبتها واجهة قديمة).
 * - صف نشط بلا قيمة وخانات وبلا غياب لا يحدث بثابت الكتابة، ويُعامل
 *   دفاعيًا كغير مرصود.
 */
fun GradeEntity.toWeekGrade(): WeekGrade {
    val components = componentScores()
    return when {
        isAbsent -> WeekGrade(isAbsent = true, isDeleted = deletedAt != null)
        !components.isEmpty -> WeekGrade(
            components = components,
            isDeleted = deletedAt != null
        )
        value != null -> WeekGrade(
            legacyTotal = value,
            isDeleted = deletedAt != null
        )
        else -> WeekGrade(isDeleted = deletedAt != null)
    }
}

/**
 * حالة الدرجة بالمجموع فقط كما يراها domain القديم:
 * ممسوح ← Deleted، غياب ← Absent، مجموع/خانات ← Recorded بالمجموع.
 */
fun GradeEntity.toGradeState(): GradeState = toWeekGrade().toGradeState()

/** حقول صف الدرجة المقابلة لحالة أسبوع نشطة (بلا مسح). */
data class GradeFields(
    val value: Double?,
    val isAbsent: Boolean,
    val assessmentScore: Double? = null,
    val homeworkScore: Double? = null,
    val attendanceScore: Double? = null,
    val legacyTotalOnly: Boolean = false
)

/**
 * تحويل حالة أسبوع نشطة إلى حقول تخزين: [GradeFields.value] مجموع
 * الخانات الحاضرة أو المجموع القديم المعلَّم، والغياب بلا قيمة.
 * غير المرصود/الممسوح لا صف نشط لهما فيرجعان null، والمسح نفسه
 * عملية مستقلة في المستودع.
 */
fun WeekGrade.toGradeFields(): GradeFields? = when {
    isDeleted -> null
    isAbsent -> GradeFields(value = null, isAbsent = true)
    !components.isEmpty -> GradeFields(
        value = components.total,
        isAbsent = false,
        assessmentScore = components.assessment,
        homeworkScore = components.homework,
        attendanceScore = components.attendance,
        legacyTotalOnly = false
    )
    legacyTotal != null -> GradeFields(
        value = legacyTotal,
        isAbsent = false,
        legacyTotalOnly = true
    )
    else -> null
}

/**
 * تحويل حالة مجموع فقط إلى حقول تخزين: المرصود مجموع قديم بلا خانات
 * معلَّم، والغياب غياب، وغير المرصود/الممسوح null.
 */
fun GradeState.toGradeFields(): GradeFields? =
    WeekGrade.fromGradeState(this).toGradeFields()
