package com.rasd.assistant.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * كيانات Room لطبقة البيانات.
 *
 * قرارات تصميم أساسية:
 * - المسح ناعم فقط: صف الدرجة يبقى وقيمته محفوظة و[GradeEntity.deletedAt] مضبوط،
 *   فيظهر في السلة 30 يومًا ثم يُحذف فيزيائيًا بعملية التنظيف اليومية.
 * - الفهرس الفريد (studentId, week) مع المسح الناعم يعني: لا يوجد صفان لنفس
 *   الطالب/الأسبوع أبدًا، حتى لو أحدهما ممسوح. إعادة الرصد على صف ممسوح لا تُنشئ
 *   صفًا جديدًا بل تستعيد نفس الصف وتحدّثه (deletedAt = null) — انظر Repository.
 * - التراجع لا يحتاج جدولًا منفصلًا: [EditLogEntity] يحفظ القيم القديمة/الجديدة
 *   وعلامة الغياب وحالة المسح، و[EditLogEntity.undoneAt] يعلّم ما تُراجع عنه.
 *   الاستعلام عن آخر عملية غير متراجع عنها داخل نافذة 30 ثانية يعمل من القاعدة
 *   نفسها، فينجو التراجع من قتل العملية (لا حالة في الذاكرة).
 */

/** فصل دراسي. النهاية العظمى افتراضيًا 40 (اختيار بدر) وقابلة للضبط لكل فصل. */
@Entity(tableName = "classes")
data class ClassEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val maxScore: Double = 40.0,
    /** الأسبوع الحالي للرصد، أو null إن لم يُضبط. يجب أن يكون من الأسابيع المسموحة. */
    val currentWeek: Int? = null,
    val createdAt: Long
)

/**
 * طالب في كشف فصل. [seatNumber] هو ترتيب الكشف/الإملاء كما أرسله بدر.
 * [normalizedName] صورة [name] بعد ArabicText.normalize للبحث والمطابقة.
 * [aliasesJoined]: الأسماء البديلة مفصولة بحرف التحكم U+001F (لا يظهر في اسم حقيقي)،
 * بدل JSON حتى لا نحتاج مكتبة تسلسل إضافية. التحويل في Mappers.
 */
@Entity(
    tableName = "students",
    foreignKeys = [
        ForeignKey(
            entity = ClassEntity::class,
            parentColumns = ["id"],
            childColumns = ["classId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["classId"]),
        Index(value = ["classId", "seatNumber"]),
        Index(value = ["classId", "normalizedName"])
    ]
)
data class StudentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val classId: Long,
    val name: String,
    val normalizedName: String,
    val aliasesJoined: String = "",
    val seatNumber: Int,
    /** الطالب غير النشط يبقى في الكشف بتاريخه، لكن لا يُرصد له جديد. */
    val active: Boolean = true
)

/**
 * درجة طالب في أسبوع واحد بثلاث خانات كما في سجل الرصد:
 * تقييم أسبوعي 20 + كراس واجب 10 + مواظبة وسلوك 10 = مجموع 40.
 * كان مسموحًا وقت الرصد؛ لو حُذف أسبوعه لاحقًا من قائمة الإعدادات يبقى
 * الصف محفوظًا كما هو، مستبعدًا من المتوسط والتصدير، ويعود للظهور
 * والحساب لو أُعيد الأسبوع إلى القائمة.
 *
 * ثابت الصف النشط، واحدة من ثلاث:
 * - خانات: خانة واحدة على الأقل غير null، و[value] = مجموع الخانات
 *   الحاضرة تلقائيًا، و[legacyTotalOnly] = false، و[isAbsent] = false.
 * - مجموع قديم بلا خانات: [value] غير null وكل الخانات null و
 *   [legacyTotalOnly] = true. هذا رصد ما قبل الترقية (أو رصد مجموع
 *   صريح): يبقى مجموعًا كما هو ولا يُوزَّع على الخانات تخمينًا.
 * - غياب: [value] والخانات null و[isAbsent] = true.
 * الصف الممسوح ([deletedAt] غير null) يحتفظ بخاناته/مجموعه/غيابه كما
 * كانت للاسترجاع من السلة.
 */
@Entity(
    tableName = "grades",
    foreignKeys = [
        ForeignKey(
            entity = StudentEntity::class,
            parentColumns = ["id"],
            childColumns = ["studentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        // فريد: صف واحد فقط لكل طالب/أسبوع، والممسوح يستعاد ولا يتكرر.
        Index(value = ["studentId", "week"], unique = true),
        Index(value = ["studentId"]),
        Index(value = ["deletedAt"])
    ]
)
data class GradeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val studentId: Long,
    val week: Int,
    /** مجموع الأسبوع: مجموع الخانات الحاضرة، أو المجموع القديم، أو null للغياب. */
    val value: Double?,
    val isAbsent: Boolean,
    val updatedAt: Long,
    /** وقت المسح الناعم، أو null إن كانت الدرجة نشطة. */
    val deletedAt: Long? = null,
    /** تقييم أسبوعي من 20، أو null إن لم يُرصد بعد/مجموع قديم/غياب. */
    val assessmentScore: Double? = null,
    /** كراس واجب من 10، أو null إن لم يُرصد بعد/مجموع قديم/غياب. */
    val homeworkScore: Double? = null,
    /** مواظبة وسلوك من 10، أو null إن لم تُرصد بعد/مجموع قديم/غياب. */
    val attendanceScore: Double? = null,
    /**
     * علامة «مجموع بلا خانات»: true حين [value] مجموع قديم من قبل
     * الترقية لثلاث خانات (أو رصد مجموع صريح) والخانات كلها null.
     * الهجرة 1←2 تضبطها لكل صف مرصود قديم؛ انظر RasdMigrations.
     */
    @ColumnInfo(defaultValue = "0")
    val legacyTotalOnly: Boolean = false
)

/** أنواع العمليات المسجلة في سجل التعديلات. */
object EditOp {
    const val CREATE = "CREATE"
    const val UPDATE = "UPDATE"
    const val DELETE = "DELETE"
    const val RESTORE = "RESTORE"
    const val UNDO = "UNDO"

    /**
     * تعديل متوسط طالب يدويًا (override) أو إلغاؤه. سطر السجل بلا أسبوع
     * وبلا درجة (week/gradeId = null)، وoldValue/newValue هما قيمة
     * الـoverride قبل/بعد (null = لا override، أي المتوسط المحسوب).
     * التراجع عنه يعيد القيمة السابقة (انظر Repository.undoLast).
     */
    const val AVERAGE_OVERRIDE = "AVERAGE_OVERRIDE"
}

/**
 * سجل كل كتابة على درجة، وهو أيضًا آلية التراجع (stack آخر 20 عملية داخل النافذة).
 *
 * ترميز الحالة قبل/بعد: (value, isAbsent, deletedAt) وخاناتها الثلاث
 * وعلامة المجموع القديم، فالتراجع عن تعديل خانة يعيد الخانات كلها كما
 * كانت لا المجموع فقط.
 * الكل null يعني «لا صف أصلًا» (غير مرصود قبل أول رصد).
 * [oldDeletedAt]/[newDeletedAt] ضروريان لتراجع دقيق: التراجع عن مسح يعيد
 * deletedAt إلى null، والتراجع عن استرجاع يعيده إلى وقته الأصلي لا وقت التراجع.
 *
 * لا مفاتيح خارجية هنا عمدًا: السجل أرشيف تدقيق يبقى حتى لو حُذف الطالب/الفصل،
 * والتراجع يتحقق من وجود الطالب قبل التطبيق (انظر Repository.undoLast).
 */
@Entity(
    tableName = "edit_log",
    indices = [
        Index(value = ["classId"]),
        Index(value = ["studentId"]),
        Index(value = ["timestamp"]),
        Index(value = ["undoneAt"])
    ]
)
data class EditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val classId: Long,
    val studentId: Long?,
    val gradeId: Long? = null,
    val week: Int?,
    /** إحدى قيم [EditOp]. */
    val opType: String,
    val oldValue: Double?,
    val oldIsAbsent: Boolean?,
    val oldDeletedAt: Long? = null,
    val newValue: Double?,
    val newIsAbsent: Boolean?,
    val newDeletedAt: Long? = null,
    /** خانات ما قبل العملية (تقييم/واجب/مواظبة) وعلامة مجموعها القديم. */
    val oldAssessmentScore: Double? = null,
    val oldHomeworkScore: Double? = null,
    val oldAttendanceScore: Double? = null,
    val oldLegacyTotalOnly: Boolean? = null,
    /** خانات ما بعد العملية وعلامة مجموعها القديم. */
    val newAssessmentScore: Double? = null,
    val newHomeworkScore: Double? = null,
    val newAttendanceScore: Double? = null,
    val newLegacyTotalOnly: Boolean? = null,
    val timestamp: Long,
    /** وقت التراجع عن هذه العملية، أو null إن لم يُتراجع عنها. */
    val undoneAt: Long? = null
)

/** أوضاع طلب التأكيد قبل الكتابة. */
object ConfirmMode {
    /** تأكيد عند الاستبدال/المسح فقط، والكتابة الأولى بلا تأكيد (سرعة الإملاء). */
    const val DESTRUCTIVE_ONLY = "DESTRUCTIVE_ONLY"
    const val ALWAYS = "ALWAYS"
    const val NEVER = "NEVER"
}

/** إعدادات التطبيق: صف واحد دائمًا بمفتاح ثابت id = 1. */
@Entity(
    tableName = "settings",
    foreignKeys = [
        ForeignKey(
            entity = ClassEntity::class,
            parentColumns = ["id"],
            childColumns = ["activeClassId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [Index(value = ["activeClassId"])]
)
data class SettingsEntity(
    @PrimaryKey val id: Int = 1,
    val activeClassId: Long? = null,
    /** نافذة التراجع بالثواني. */
    val undoWindowSec: Int = 30,
    /** بقاء الممسوح في السلة بالأيام قبل الحذف الفيزيائي. */
    val trashRetentionDays: Int = 30,
    /** سرعة إملاء المتوسطات (معامل سرعة نطق TTS). */
    val dictationSpeed: Float = 1.0f,
    val ttsEnabled: Boolean = true,
    /** إحدى قيم [ConfirmMode]. */
    val confirmMode: String = ConfirmMode.DESTRUCTIVE_ONLY,
    /**
     * الأسابيع المسموح الرصد فيها حاليًا، CSV مرتبة (مثل "2,3,4").
     * قابلة للتعديل من الإعدادات؛ الافتراضي قائمة الأسابيع الأصلية الـ12.
     * حذف أسبوع منها لا يمسّ صفوف درجاته: تبقى محفوظة ومستبعدة من
     * المتوسط والتصدير حتى يُعاد الأسبوع إلى القائمة.
     * التحقق (غير فارغة، فريدة، مرتبة، 1..52) في Repository عبر WeeksConfig.
     */
    val allowedWeeksCsv: String = "2,3,4,5,7,8,9,10,11,13,14,15",
    /**
     * المقسوم عليه اليدوي للمتوسط، مستقل عن قائمة الأسابيع.
     * null = تلقائي: يتبع عدد الأسابيع المسموحة الحالي. قيمة موجبة =
     * المتوسط هو المجموع ÷ هذه القيمة مهما كان عدد الأسابيع.
     */
    val divisorOverride: Int? = null,
    /**
     * طريقة تقريب عرض/نطق المتوسط: "EXACT" أو "HALF" أو "INTEGER"
     * (قيم domain.AverageRounding). للعرض فقط، لا تغيّر أي قيمة مخزنة.
     */
    val averageRounding: String = "EXACT"
)

/**
 * متوسط طالب معدّل يدويًا (override): يسبق المتوسط المحسوب في العرض
 * والتصدير مميزًا بعلامة «*»، دون مساس بالدرجات أو المجموع.
 *
 * كيان منفصل لا حقل في الطالب، لأنه الأنظف: غياب الصف = لا override
 * (المتوسط المحسوب)، و[updatedAt] يخدم دمج النسخ الاحتياطية
 * «الأحدث يفوز»، وحذف الطالب يمسحه بالتتابع. إلغاء الـoverride حذف
 * للصف نفسه (ويُسجَّل في edit_log بقيمته السابقة للتراجع).
 */
@Entity(
    tableName = "average_overrides",
    foreignKeys = [
        ForeignKey(
            entity = StudentEntity::class,
            parentColumns = ["id"],
            childColumns = ["studentId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class AverageOverrideEntity(
    @PrimaryKey val studentId: Long,
    /** المتوسط اليدوي المعروض؛ غير سالب ومحدود (يتحقق Repository). */
    val value: Double,
    val updatedAt: Long
)
