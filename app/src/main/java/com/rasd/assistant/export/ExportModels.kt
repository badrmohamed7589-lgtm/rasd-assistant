package com.rasd.assistant.export

import com.rasd.assistant.domain.AllowedWeeks
import com.rasd.assistant.domain.AverageCalculator
import com.rasd.assistant.domain.AverageResult
import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.GradeComponent
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.WeekGrade
import com.rasd.assistant.domain.WeeksConfig
import com.rasd.assistant.domain.formatAverage
import com.rasd.assistant.domain.formatGrade

/**
 * نماذج إدخال نقية للتصدير والنسخ الاحتياطي.
 * طبقة الواجهة/البيانات تحوّل كيانات Room إلى هذه النماذج، فلا تعتمد
 * حزمة التصدير على Room ولا على أندرويد في نماذجها الأساسية.
 */

/** طالب واحد بدرجاته، بترتيب الكشف كما يصل في قائمة الفصل. */
data class StudentExportData(
    val id: String,
    val name: String,
    val seatNumber: Int? = null,
    /**
     * خريطة أسبوع ← حالة بالمجموع فقط (توافق الواجهة القديمة)؛ الأسبوع
     * الغائب من الخريطة = غير مرصود. المرصود هنا مجموع بلا خانات.
     */
    val grades: Map<Int, GradeState> = emptyMap(),
    val updatedAtMillis: Long = 0L,
    /**
     * خريطة أسبوع ← حالة كاملة بثلاث خانات (تقييم 20/واجب 10/مواظبة 10).
     * تغلب [grades] عند وجود الأسبوع في الاثنتين، وهي ما يجب أن تمرره
     * الواجهة بعد الترقية حتى تظهر الخانات في الجدول.
     */
    val weekGrades: Map<Int, WeekGrade> = emptyMap()
) {
    init {
        // درجات أسبوع محذوف حاليًا من قائمة الإعدادات تبقى محفوظة وتصل هنا
        // كما هي؛ تُستبعد من الأعمدة والمتوسط وقت التصدير لا عند البناء.
        // التحقق هنا بنيوي فقط: أسبوع داخل 1..52.
        require(grades.keys.all { it in 1..52 } && weekGrades.keys.all { it in 1..52 }) {
            "درجات الطالب $name تحتوي أسبوعًا خارج 1..52"
        }
    }

    /** حالة أسبوع كاملة بخاناته، والغائب من الخريطتين غير مرصود. */
    fun weekGradeOf(week: Int): WeekGrade =
        weekGrades[week]
            ?: grades[week]?.let { WeekGrade.fromGradeState(it) }
            ?: WeekGrade.UNRECORDED

    /** حالة أسبوع بالمجموع فقط، والغائب من الخريطة غير مرصود. */
    fun gradeOf(week: Int): GradeState = weekGradeOf(week).toGradeState()

    /** هل في الأسابيع المسموحة مجموع قديم بلا خانات؟ (لإظهار الحاشية) */
    fun hasLegacyTotalIn(weeks: List<Int>): Boolean =
        weeks.any { weekGradeOf(it).isLegacyTotalOnly && !weekGradeOf(it).isDeleted }

    /**
     * المجموع والمتوسط (÷[divisor] أو عدد [weeks] إن كان null) والمتوسط
     * المرصود وعدد الغياب، من domain مباشرة. درجات خارج [weeks]
     * مستبعدة من الحساب كله. الـoverride اليدوي لا يدخل هنا؛ يطبقه
     * المصدّر على العرض من [ClassExportData.averageOverrides].
     */
    fun averageOver(weeks: List<Int>, divisor: Int? = null): AverageResult =
        AverageCalculator.computeWeekGrades(
            weeks.associateWith { weekGradeOf(it) }, weeks, divisor
        )

    /** متوسط على القائمة الافتراضية؛ المصدّرون يستخدمون [averageOver] بقائمة الفصل. */
    val average: AverageResult get() = averageOver(AllowedWeeks.weeks)
}

/** كشف فصل كامل جاهز للتصدير. ترتيب [students] هو ترتيب الكشف النهائي. */
data class ClassExportData(
    val classId: String,
    val className: String,
    val maxScore: Double,
    val students: List<StudentExportData>,
    val schoolName: String = "",
    /** وصف الفترة كما يظهر في رأس التقرير، مثل «الفصل الدراسي الأول». */
    val periodLabel: String = "",
    val updatedAtMillis: Long = 0L,
    /**
     * الأسابيع المسموحة حاليًا من الإعدادات: أعمدة التصدير ومقام المتوسط.
     * الافتراضي القائمة الأصلية. درجات الطلاب خارجها مستبعدة من كل
     * المصدّرين (CSV/XLSX/PDF) وباقية محفوظة في قاعدة البيانات.
     */
    val allowedWeeks: List<Int> = AllowedWeeks.weeks,
    /**
     * المقسوم عليه اليدوي من الإعدادات، مستقل عن عدد الأسابيع.
     * null = تلقائي: عدد [allowedWeeks]. وسم المتوسط يعرض الفعلي.
     */
    val divisor: Int? = null,
    /**
     * متوسطات معدّلة يدويًا: studentId ← قيمة. تسبق المحسوب في العرض
     * مميزة بعلامة «*» وحاشية، دون تغيير المجموع أو الدرجات.
     */
    val averageOverrides: Map<String, Double> = emptyMap(),
    /** طريقة تقريب عرض المتوسط؛ للعرض فقط، لا تغيّر أي قيمة محسوبة. */
    val rounding: AverageRounding = AverageRounding.EXACT
) {
    init {
        require(maxScore > 0.0) { "النهاية العظمى يجب أن تكون أكبر من صفر" }
        WeeksConfig(allowedWeeks) // غير فارغة، فريدة، مرتبة، 1..52
        require(divisor == null || divisor > 0) {
            "المقسوم عليه يجب أن يكون أكبر من صفر أو تلقائيًا"
        }
        require(averageOverrides.values.all { it.isFinite() && it >= 0.0 }) {
            "متوسط يدوي غير صالح"
        }
    }

    /** المقسوم عليه الفعلي المعروض في وسم المتوسط. */
    val effectiveDivisor: Int get() = divisor ?: allowedWeeks.size

    /** هل لأي طالب في الكشف متوسط يدوي؟ (لإظهار الحاشية) */
    val hasAverageOverrides: Boolean
        get() = students.any { it.id in averageOverrides }

    /** هل في الكشف مجموع قديم بلا خانات داخل الأسابيع المسموحة؟ */
    val hasLegacyTotals: Boolean
        get() = students.any { it.hasLegacyTotalIn(allowedWeeks) }
}

/**
 * سطر في سجل التعديلات. القيم نصوص عرض جاهزة («18.5»/«غ»/«—») حتى
 * لا يرتبط التصدير بشكل تخزين السجل في قاعدة البيانات.
 */
data class EditLogExportData(
    val id: String,
    val timestampMillis: Long,
    val action: String,
    val className: String = "",
    val studentName: String = "",
    val week: Int? = null,
    val oldValue: String = "",
    val newValue: String = "",
    /** خانة التعديل إن كان لخانة بعينها («واجب»)، أو فارغ للمجموع/الأسبوع كله. */
    val component: String = "",
    /** مصدر التعديل: صوت/لمس/تراجع... كما تسجّله طبقة البيانات. */
    val source: String = ""
)

/** تنسيق موحّد للأرقام في كل صيغ التصدير. */
object ExportFormat {

    /** حاشية المتوسط المعدّل يدويًا، تظهر عند وجود override في الكشف. */
    const val AVERAGE_OVERRIDE_FOOTNOTE: String = "* متوسط معدّل يدويًا"

    /** حاشية المجموع القديم بلا خانات، تظهر عند وجوده في الكشف. */
    const val LEGACY_TOTAL_FOOTNOTE: String =
        "أسبوع بمجموع فقط وشرطات في خاناته: مجموع قديم قبل رصد الخانات، لم يُوزَّع عليها"

    /** وسوم خانات الأسبوع بحدودها كما في السجل: تقييم (20) واجب (10) مواظبة (10) مجموع (40). */
    val componentLabels: List<String> = listOf(
        "تقييم (${formatGrade(GradeComponent.ASSESSMENT.maxScore)})",
        "واجب (${formatGrade(GradeComponent.HOMEWORK.maxScore)})",
        "مواظبة (${formatGrade(GradeComponent.ATTENDANCE.maxScore)})",
        "مجموع (${formatGrade(GradeComponent.TOTAL_MAX_SCORE)})"
    )

    /** وسم عمود المتوسط بالمقسوم عليه الفعلي، مثل «المتوسط (÷3)». */
    fun averageLabel(weeks: List<Int>, divisor: Int? = null): String =
        "المتوسط (÷${divisor ?: weeks.size})"

    /**
     * رؤوس أعمدة كشف الفصل الأفقي بالترتيب المنطقي (يُعرض RTL):
     * لكل أسبوع في [weeks] أربعة أعمدة بنفس مربعات السجل
     * (تقييم/واجب/مواظبة/مجموع)، ثم المجموع الكلي ووسم متوسط
     * بالمقسوم عليه الفعلي.
     */
    fun classHeaders(
        weeks: List<Int> = AllowedWeeks.weeks,
        divisor: Int? = null
    ): List<String> =
        listOf("م", "الاسم") +
            weeks.flatMap { week -> componentLabels.map { "أسبوع $week $it" } } +
            listOf("المجموع الكلي", averageLabel(weeks, divisor), "المتوسط المرصود", "عدد الغياب")

    /** رؤوس تقرير طالب عمودي: الأسبوع وخاناته الأربع. */
    fun studentWeekHeaders(): List<String> = listOf("الأسبوع") + componentLabels

    /** رمز خانة أسبوع: الرقم، أو «غ» للغياب، أو «—» لغير المرصود/الممسوح. */
    fun cellSymbol(state: GradeState): String = state.displaySymbol

    /** رمز خانة بعينها: الرقم، أو «غ» في غياب الأسبوع، أو «—». */
    fun cellSymbol(weekGrade: WeekGrade, component: GradeComponent): String =
        weekGrade.componentSymbol(component)

    /** رمز مجموع الأسبوع: الرقم، أو «غ»، أو «—». */
    fun totalSymbol(weekGrade: WeekGrade): String = weekGrade.displaySymbol

    /**
     * خلايا أسبوع الأربع بالترتيب: تقييم، واجب، مواظبة، مجموع.
     * الغياب «غ» في الأربع، وغير المرصود/الممسوح «—» في الأربع،
     * والمجموع القديم بلا خانات شرطات في الخانات وقيمته في المجموع،
     * والمرصود جزئيًا قيم حاضرة وشرطات للغائب ومجموع الحاضر.
     */
    fun weekCells(weekGrade: WeekGrade): List<String> =
        GradeComponent.entries.map { weekGrade.componentSymbol(it) } +
            totalSymbol(weekGrade)

    /** مجموع بلا كسور زائدة. */
    fun sum(value: Double): String = formatGrade(value)

    /**
     * متوسط للعرض بطريقة التقريب المختارة؛ [override] اليدوي يسبق
     * المحسوب ويُميَّز بعلامة «*» (تنسيق domain الموحّد).
     */
    fun average(
        value: Double,
        rounding: AverageRounding = AverageRounding.EXACT,
        override: Double? = null
    ): String = formatAverage(value, rounding, override)

    /** المتوسط المرصود بنفس تقريب العرض، أو «—» إن لم يُرصد أي أسبوع بعد. */
    fun observedAverage(
        result: AverageResult,
        rounding: AverageRounding = AverageRounding.EXACT
    ): String = result.observedAverage?.let { average(it, rounding) } ?: "—"

    /** النهاية العظمى بلا كسور زائدة. */
    fun maxScore(value: Double): String = formatGrade(value)
}

/** بيانات نسخة احتياطية كاملة، نقية وقابلة للدمج والاختبار بلا أندرويد. */
data class BackupData(
    val schemaVersion: Int,
    val exportedAtMillis: Long,
    val classes: List<BackupClass>,
    val editLogs: List<EditLogExportData> = emptyList(),
    /**
     * إعدادات عامة مفتاح←قيمة نصية؛ التحويل لأنواعها مسؤولية طبقة البيانات.
     * قائمة الأسابيع المسموحة تُحفظ هنا بمفتاح [BackupCore.SETTING_ALLOWED_WEEKS]
     * وقيمة CSV كما في الإعدادات، والمقسوم عليه اليدوي بمفتاح
     * [BackupCore.SETTING_DIVISOR_OVERRIDE] (غيابه = غير محدد، وقيمته
     * الفارغة = تلقائي)، وطريقة التقريب بمفتاح
     * [BackupCore.SETTING_AVERAGE_ROUNDING]. يتحقق منها BackupCore
     * عند التصدير/الاستيراد.
     */
    val settings: Map<String, String> = emptyMap(),
    val settingsUpdatedAtMillis: Long = 0L
)

data class BackupClass(
    val id: String,
    val name: String,
    val maxScore: Double,
    val updatedAtMillis: Long = 0L,
    val students: List<BackupStudent> = emptyList()
)

data class BackupStudent(
    val id: String,
    val name: String,
    val seatNumber: Int? = null,
    val aliases: List<String> = emptyList(),
    val updatedAtMillis: Long = 0L,
    val grades: List<BackupGrade> = emptyList(),
    /** متوسط معدّل يدويًا إن وُجد، وإلا null (يُعرض المحسوب). */
    val averageOverride: Double? = null,
    /** وقت آخر تعديل للـoverride، لدمج «الأحدث يفوز» حتى عند إلغائه. */
    val averageOverrideUpdatedAtMillis: Long = 0L
)

data class BackupGrade(
    val week: Int,
    val state: GradeState,
    val updatedAtMillis: Long = 0L,
    /**
     * خانات الأسبوع الثلاث إن رُصدت، و[state] حينها Recorded بمجموعها
     * (أو Deleted لممسوح محفوظة خاناته في السلة). null = مجموع بلا
     * خانات: نسخة قديمة قبل الترقية أو مجموع صريح، ويبقى مجموعًا.
     */
    val components: ComponentScores? = null,
    /** علامة «مجموع بلا خانات» صريحة في النسخ الجديدة. */
    val legacyTotalOnly: Boolean = false
) {
    /** حالة الأسبوع الكاملة كما تُستعاد. */
    fun toWeekGrade(): WeekGrade = when {
        state == GradeState.Absent -> WeekGrade.ABSENT
        components != null -> WeekGrade(
            components = components,
            isDeleted = state == GradeState.Deleted
        )
        state is GradeState.Recorded -> WeekGrade(legacyTotal = state.value)
        state == GradeState.Deleted -> WeekGrade(isDeleted = true)
        else -> WeekGrade.UNRECORDED
    }
}

/** ملخص يُعرض للمستخدم قبل تنفيذ الاستيراد. */
data class BackupPreview(
    val schemaVersion: Int,
    val exportedAtMillis: Long,
    val classNames: List<String>,
    val studentCount: Int,
    val gradeCount: Int,
    val editLogCount: Int,
    /** عدد الفصول الموجودة حاليًا بنفس المعرّف، أي التي ستتأثر بالدمج/الاستبدال. */
    val conflictingClassCount: Int
)

/** أنواع MIME وامتدادات ملفات التصدير، لاستخدامها مع ShareHelper. */
object ExportMimeTypes {
    const val CSV: String = "text/csv"
    const val XLSX: String =
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    const val PDF: String = "application/pdf"
    // النسخة الاحتياطية: BackupManager.MIME_TYPE وBackupManager.FILE_EXTENSION
}

/** خطأ نسخة احتياطية برسالة عربية صالحة للعرض المباشر على المستخدم. */
class BackupException(message: String) : Exception(message)
