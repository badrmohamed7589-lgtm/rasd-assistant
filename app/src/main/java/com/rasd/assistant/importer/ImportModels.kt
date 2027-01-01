package com.rasd.assistant.importer

import com.rasd.assistant.domain.Student
import kotlin.math.abs

/**
 * نماذج معاينة استيراد الأسماء والدرجات من Excel/CSV.
 *
 * الاستيراد معاينة فقط: [GradeImportParser.parse] لا يحفظ شيئًا ولا يلمس
 * قاعدة البيانات. طبقة الواجهة تعرض [ImportPreview] للمستخدم، وبعد تأكيده
 * تحوّل الصفوف الجاهزة إلى طلاب/درجات بنفسها.
 *
 * النواة نقية تمامًا (بلا android.*) لتعمل في اختبارات JVM.
 */

/** صيغة الملف كما كُشفت فعليًا (بالبصمة أولًا ثم الامتداد). */
enum class ImportSourceFormat { CSV, XLSX }

/** نوع عمود مكشوف من صف العناوين. */
enum class ImportColumnKind {
    /** رقم الجلوس/المسلسل. */
    SEAT_NUMBER,

    /** اسم الطالب. */
    NAME,

    /** تقييم أسبوعي، نهايته العظمى 20 افتراضيًا. */
    WEEK_ASSESSMENT,

    /** كراس الواجب، نهايته العظمى 10 افتراضيًا. */
    WEEK_HOMEWORK,

    /** مواظبة وسلوك، نهايته العظمى 10 افتراضيًا. */
    WEEK_ATTENDANCE,

    /** مجموع الأسبوع، نهايته العظمى 40 افتراضيًا. */
    WEEK_TOTAL,

    /** عمود معروف لا يُستورد (متوسط، عدد غياب، ملاحظات...) أو غير معروف. */
    IGNORED
}

/**
 * عمود واحد كما فهمه الكاشف، لتعرضه الواجهة قبل الحفظ.
 * [week] غير null لأعمدة الدرجات فقط.
 */
data class DetectedColumn(
    val index: Int,
    val header: String,
    val kind: ImportColumnKind,
    val week: Int? = null
)

/**
 * درجات أسبوع واحد لطالب كما وردت في الملف، بلا أي تعديل أو قصّ.
 * الخانة الغائبة من الملف أو الفارغة = null (غير مرصودة)، والغياب
 * «غ» = [absent] بلا قيم رقمية.
 */
data class WeekGrades(
    val week: Int,
    val assessment: Double? = null,
    val homework: Double? = null,
    val attendance: Double? = null,
    val total: Double? = null,
    val absent: Boolean = false
) {
    /** هل وردت أي خانة لهذا الأسبوع (رقم أو غياب)؟ */
    val hasAnyValue: Boolean
        get() = absent || assessment != null || homework != null ||
            attendance != null || total != null

    /** مجموع الخانات الثلاث إن اكتملت كلها، وإلا null (لا تخمين لخانة ناقصة). */
    val componentSum: Double?
        get() = if (assessment != null && homework != null && attendance != null) {
            assessment + homework + attendance
        } else {
            null
        }

    /**
     * مجموع الأسبوع الفعّال: المجموع المصرّح به إن وُجد، وإلا مجموع
     * الخانات الثلاث إن اكتملت، وإلا null. الغائب مجموعه الفعّال صفر
     * عند حساب المتوسط، لكنه يبقى مميزًا بـ[absent] هنا.
     */
    val effectiveTotal: Double?
        get() = total ?: componentSum

    /** هل يختلف المجموع المصرّح به عن مجموع الخانات المكتملة؟ */
    val totalMismatch: Boolean
        get() {
            val sum = componentSum ?: return false
            val declared = total ?: return false
            return abs(declared - sum) > 0.001
        }
}

enum class ImportIssueSeverity { ERROR, WARNING }

enum class ImportIssueCode {
    /** ملف فارغ أو بلا صفوف بيانات. */
    EMPTY_FILE,

    /** صيغة غير مدعومة (مثل XLS القديم أو ملف ثنائي). */
    UNSUPPORTED_FORMAT,

    /** ملف تالف: ZIP/XML غير سليم أو تجاوز حدود الحجم الآمنة. */
    CORRUPT_FILE,

    /** لم يُعثر على صف عناوين فيه عمود اسم. */
    NO_NAME_COLUMN,

    /** الورقة المطلوبة بالاسم غير موجودة في مصنف XLSX. */
    SHEET_NOT_FOUND,

    /** لا صف عناوين؛ فُسّرت الأعمدة موضعيًا (أسماء فقط أو رقم+اسم). */
    NO_HEADER_ROW,

    /** أعمدة درجات بلا رقم أسبوع؛ رُتّبت تسلسليًا من أسبوع البداية. */
    WEEKS_INFERRED_SEQUENTIALLY,

    /** رقم الأسبوع أُخذ من صف العنوان فوق خانات الدرجات. */
    WEEK_FROM_TITLE_ROW,

    /** عمود غير معروف أو مكرر تم تجاهله. */
    COLUMN_IGNORED,

    /** خلايا بصيغ Excel بلا قيمة محسوبة مخزنة في الملف. */
    FORMULA_WITHOUT_CACHED_VALUE,

    /** صفوف تذييل/توقيع أو عناوين مكررة تم تخطيها. */
    ROWS_SKIPPED,

    /** اسم مفقود في صف فيه بيانات. */
    MISSING_NAME,

    /** الاسم نفسه (بعد التطبيع) مكرر داخل الملف. */
    DUPLICATE_NAME,

    /** رقم الجلوس نفسه مكرر داخل الملف. */
    DUPLICATE_SEAT,

    /** رقم جلوس غير رقمي؛ تُرك فارغًا. */
    SEAT_NOT_NUMBER,

    /** الاسم نفسه رقم، غالبًا إزاحة أعمدة. */
    NAME_IS_NUMBER,

    /** خلية درجة ليست رقمًا ولا «غ». */
    GRADE_NOT_NUMBER,

    /** درجة خارج حدود خاناتها (بلا قصّ). */
    GRADE_OUT_OF_RANGE,

    /** المجموع المصرّح به لا يساوي مجموع الخانات. */
    TOTAL_MISMATCH,

    /** غياب ودرجة رقمية في الأسبوع نفسه؛ أُبقي الرقم. */
    ABSENT_WITH_GRADES,

    /** خلايا زائدة عن أعمدة العناوين فيها قيم. */
    EXTRA_CELLS,

    /** الاسم يطابق أكثر من طالب موجود؛ يحتاج مراجعة يدوية. */
    AMBIGUOUS_MATCH,

    /** رقم الجلوس في الملف يختلف عن المسجل للطالب المطابق. */
    SEAT_DIFFERS_FROM_EXISTING
}

/**
 * ملاحظة عربية جاهزة للعرض. [columnIndex] و[week] و[rawValue] تساعد
 * الواجهة على تمييز الخلية المقصودة إن وُجدت.
 */
data class ImportIssue(
    val code: ImportIssueCode,
    val severity: ImportIssueSeverity,
    val messageAr: String,
    val columnIndex: Int? = null,
    val week: Int? = null,
    val rawValue: String? = null
)

/** مرشح موجود لمطابقة غامضة، بلا تخمين بين المرشحين. */
data class ExistingCandidate(
    val studentId: String,
    val name: String,
    val seatNumber: Int? = null
)

/**
 * نتيجة مطابقة اسم مستورد بطلاب الفصل الموجودين.
 * المطابقة تامة أو مطبّعة فقط (همزات/ة/ى/تشكيل)؛ لا مطابقة تقريبية
 * ولا بالاسم الأول وحده، والغامض يُعلَّم للمراجعة.
 */
sealed class NameImportMatch {

    /** الاسم مطابق حرفيًا (بعد قصّ المسافات الطرفية) لطالب موجود. */
    data class Exact(val studentId: String, val existingName: String) : NameImportMatch()

    /** الاسم مطابق بعد التطبيع العربي فقط (أحمد/احمد، فاطمة/فاطمه...). */
    data class Normalized(val studentId: String, val existingName: String) : NameImportMatch()

    /** أكثر من طالب موجود محتمل؛ لا اختيار تلقائي. */
    data class Ambiguous(val candidates: List<ExistingCandidate>) : NameImportMatch()

    /** لا طالب موجود بهذا الاسم؛ سيُنشأ طالب جديد إن أكّد المستخدم. */
    object NewStudent : NameImportMatch()
}

/**
 * صف طالب واحد في المعاينة.
 * [sourceRowNumber] رقم الصف في الملف الأصلي (يبدأ من 1) ليرجع إليه
 * المستخدم في Excel عند وجود خطأ.
 */
data class ImportRow(
    val sourceRowNumber: Int,
    val seatNumber: Int?,
    val name: String,
    val weeks: List<WeekGrades>,
    val match: NameImportMatch,
    val issues: List<ImportIssue>
) {
    val hasErrors: Boolean
        get() = issues.any { it.severity == ImportIssueSeverity.ERROR }

    /** يحتاج قرارًا يدويًا قبل الحفظ (مطابقة غامضة). */
    val needsReview: Boolean
        get() = match is NameImportMatch.Ambiguous

    /** جاهز للحفظ كما هو: بلا أخطاء وبلا غموض. التحذيرات لا تمنع. */
    val isReady: Boolean
        get() = !hasErrors && !needsReview

    fun weekGrades(week: Int): WeekGrades? = weeks.firstOrNull { it.week == week }
}

/**
 * معاينة الاستيراد الكاملة. عند خطأ قاتل (ملف تالف/صيغة غير مدعومة/
 * لا عمود اسم) تكون [rows] فارغة و[fileIssues] فيها الخطأ، بدل رمي
 * استثناء على الواجهة.
 */
data class ImportPreview(
    val format: ImportSourceFormat?,
    val fileName: String?,
    /** اسم الورقة المستوردة في XLSX، وnull في CSV. */
    val sheetName: String?,
    /** كل أوراق XLSX المتاحة، لتتيح الواجهة إعادة التحليل بورقة أخرى. */
    val sheetNames: List<String>,
    /** فاصل CSV المكشوف (',' أو ';' أو '\t')، وnull في XLSX. */
    val delimiter: Char?,
    /** ترميز CSV المستخدم فعليًا (UTF-8 أو windows-1256 عند الحاجة). */
    val encodingName: String?,
    /** رقم أول صف عناوين في الملف (يبدأ من 1؛ قد يليه صف خانات)، وnull عند غيابه. */
    val headerRowNumber: Int?,
    val columns: List<DetectedColumn>,
    val rows: List<ImportRow>,
    val fileIssues: List<ImportIssue>,
    /** صفوف فارغة/تذييل/عناوين مكررة تم تخطيها. */
    val skippedRowCount: Int
) {
    /** هل توجد معاينة قابلة للعرض والحفظ بعد التأكيد؟ */
    val isUsable: Boolean
        get() = rows.isNotEmpty() &&
            fileIssues.none { it.severity == ImportIssueSeverity.ERROR }

    val readyRows: List<ImportRow> get() = rows.filter { it.isReady }
    val errorRows: List<ImportRow> get() = rows.filter { it.hasErrors }
    val reviewRows: List<ImportRow> get() = rows.filter { it.needsReview }
    val newStudentCount: Int
        get() = rows.count { it.match is NameImportMatch.NewStudent }
    val matchedCount: Int
        get() = rows.count {
            it.match is NameImportMatch.Exact || it.match is NameImportMatch.Normalized
        }

    /** الأسابيع التي وُجدت لها أعمدة درجات، مرتبة. */
    val detectedWeeks: List<Int>
        get() = columns.mapNotNull { it.week }.distinct().sorted()
}

/**
 * خيارات الاستيراد. الحدود الافتراضية هي خانات سجل الرصد:
 * تقييم 20 + واجب 10 + مواظبة 10 = مجموع 40.
 */
data class ImportOptions(
    val maxAssessment: Double = 20.0,
    val maxHomework: Double = 10.0,
    val maxAttendance: Double = 10.0,
    val maxTotal: Double = 40.0,
    /**
     * الأسبوع الذي تُنسب إليه أعمدة الدرجات بلا رقم أسبوع (وتتابع
     * تسلسليًا بعده عند تكرار الخانات). الواجهة تستطيع سؤال المستخدم
     * وإعادة التحليل بقيمة أخرى.
     */
    val defaultWeek: Int = 1,
    /** ورقة XLSX المطلوبة بالاسم؛ null = الورقة الأولى. */
    val sheetName: String? = null,
    /** فاصل CSV مفروض؛ null = كشف تلقائي بين ',' و';' وtab. */
    val csvDelimiter: Char? = null,
    /** حد أقصى لصفوف البيانات؛ حماية من ملفات ضخمة/تالفة. */
    val maxDataRows: Int = 5000,
    /** حد أقصى للأعمدة المقروءة. */
    val maxColumns: Int = 200
) {
    init {
        require(maxAssessment > 0 && maxHomework > 0 && maxAttendance > 0 && maxTotal > 0) {
            "حدود الدرجات يجب أن تكون أكبر من صفر"
        }
        require(defaultWeek in 1..52) { "أسبوع البداية يجب أن يكون بين 1 و52" }
        require(maxDataRows > 0 && maxColumns > 0) { "حدود الحجم يجب أن تكون أكبر من صفر" }
        require(csvDelimiter == null || csvDelimiter in listOf(',', ';', '\t')) {
            "فاصل CSV المدعوم: فاصلة أو فاصلة منقوطة أو tab"
        }
    }
}

/** طالب موجود كما يراه المستورد؛ اختصار لبناء [Student] عند الحاجة. */
fun existingStudent(id: String, name: String, seatNumber: Int? = null): Student =
    Student(id = id, name = name, seatNumber = seatNumber)
