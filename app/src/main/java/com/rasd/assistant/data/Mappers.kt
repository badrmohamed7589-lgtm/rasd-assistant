package com.rasd.assistant.data

import com.rasd.assistant.domain.ArabicText
import com.rasd.assistant.domain.ClassConfig
import com.rasd.assistant.domain.GradeState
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

/**
 * حالة الدرجة كما يراها domain:
 * ممسوح ← Deleted، غياب ← Absent، قيمة ← Recorded.
 * صف نشط بلا قيمة وبلا غياب لا يحدث بثابت الكتابة، ويُعامل دفاعيًا كغير مرصود.
 */
fun GradeEntity.toGradeState(): GradeState = when {
    deletedAt != null -> GradeState.Deleted
    isAbsent -> GradeState.Absent
    value != null -> GradeState.Recorded(value)
    else -> GradeState.Unrecorded
}

/** حقول صف الدرجة المقابلة لحالة domain نشطة (بلا مسح). */
data class GradeFields(val value: Double?, val isAbsent: Boolean)

/**
 * تحويل حالة نشطة إلى حقول تخزين. Unrecorded/Deleted لا صف لهما أصلًا
 * (أو صف ممسوح) فيرجعان null، والمسح نفسه عملية مستقلة في المستودع.
 */
fun GradeState.toGradeFields(): GradeFields? = when (this) {
    is GradeState.Recorded -> GradeFields(value = value, isAbsent = false)
    GradeState.Absent -> GradeFields(value = null, isAbsent = true)
    GradeState.Unrecorded, GradeState.Deleted -> null
}
