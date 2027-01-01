package com.rasd.assistant.ui

import com.rasd.assistant.domain.AllowedWeeks
import com.rasd.assistant.domain.AverageCalculator
import com.rasd.assistant.domain.AverageResult
import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.DictationState
import com.rasd.assistant.domain.GradeComponent
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.ParseResult
import com.rasd.assistant.domain.Student
import com.rasd.assistant.domain.WeekGrade
import com.rasd.assistant.importer.ImportPreview
import com.rasd.assistant.ocr.NameReviewSession

/**
 * أنواع حالة الواجهة الخاصة بها؛ RasdViewModel يحوّل كيانات Room إليها.
 * النهاية العظمى والأسبوع الحالي لكل فصل (ClassEntity) لا إعداد عام.
 */

/** فصل دراسي (٣ فصول افتراضيًا). */
data class ClassInfo(
    val id: Long,
    val name: String,
    val maxScore: Double = 40.0,
    val currentWeek: Int? = null
)

/** إعدادات عامة. النهاية العظمى افتراضيًا ٤٠ كما اختار بدر. */
data class AppSettings(
    val maxScore: Double = 40.0,
    val currentWeek: Int = 2,
    /** سرعة إملاء المتوسطات = معامل سرعة نطق TTS (٠٫٥–١٫٥). */
    val dictationSpeed: Float = 1.0f,
    val ttsEnabled: Boolean = true,
    val ttsRate: Float = 1.0f
)

/** عنصر في سلة المحذوفات (تُحذف نهائيًا بعد ٣٠ يومًا من deletedAtMillis). */
data class TrashItem(
    val id: Long,
    val description: String,
    val studentName: String = "",
    val className: String = "",
    val deletedAtMillis: Long,
    val expiresAtMillis: Long = deletedAtMillis + TRASH_RETENTION_MS
) {
    companion object {
        const val TRASH_RETENTION_MS: Long = 30L * 24 * 60 * 60 * 1000
    }
}

/** سطر في سجل التعديلات. */
data class EditLogEntry(
    val id: Long,
    val timestampMillis: Long,
    val description: String,
    val studentName: String = "",
    val week: Int? = null
)

/** درجة واحدة معروفة الطالب والأسبوع (لآخر درجة مثلًا). */
data class GradeEntry(
    val studentId: String,
    val studentName: String,
    val week: Int,
    val weekGrade: WeekGrade
)

/** وضع شاشة الأمر الصوتي حسب الزر الذي فُتحت منه في الرئيسية. */
enum class VoiceMode { RECORD, RETRIEVE, AVERAGE, GENERAL }

/** تنقّل بسيط بحالة، بلا مكتبة navigation (تقليل اعتماديات). */
sealed class Screen {
    object Home : Screen()
    data class Voice(val mode: VoiceMode = VoiceMode.GENERAL) : Screen()
    object Students : Screen()
    object GradesGrid : Screen()
    object Dictation : Screen()
    object Trash : Screen()
    object EditLog : Screen()
    object Settings : Screen()
    object Export : Screen()
    /** استيراد أسماء ودرجات من CSV/XLSX بمعاينة وتأكيد صريح. */
    object Import : Screen()
    /** أسماء من صورة سجل (OCR مطبوع) بمراجعة وتأكيد صريح. */
    object PhotoNames : Screen()
}

/**
 * كتابة واحدة على أسبوع طالب، كما سينفذها RasdViewModel.confirmPending
 * عبر Repository بعد التأكيد الصريح فقط:
 * - [Components]: خانات مذكورة تُدمج فوق الحالية (غير المذكور يبقى).
 * - [Component]: خانة بعينها؛ value = null مسح تلك الخانة فقط.
 * - [Total]: مجموع الأسبوع كله بلا خانات (يستبدل الخانات إن وُجدت).
 * - [Absence]: غياب الأسبوع كله. [DeleteWeek]: مسح الأسبوع ناعمًا للسلة.
 */
sealed class PendingWrite {
    data class Components(val components: ComponentScores) : PendingWrite()
    data class Component(
        val component: GradeComponent,
        val value: Double?
    ) : PendingWrite()
    data class Total(val value: Double) : PendingWrite()
    object Absence : PendingWrite()
    object DeleteWeek : PendingWrite()

    val isDelete: Boolean
        get() = this is DeleteWeek || (this is Component && value == null)
}

/**
 * عملية كتابة تنتظر تأكيدًا صريحًا (أيوه/لأ) قبل أي حفظ/تعديل/مسح.
 * لا تُنفَّذ أبدًا قبل confirmPending(). [resulting] معاينة الأسبوع
 * بعد التنفيذ (بدمج الخانات فوق [previous] كما يفعل المستودع) ليعرض
 * التأكيد الخانات والمجموع قبل الحفظ.
 */
data class PendingAction(
    val studentId: String,
    val studentName: String,
    val week: Int,
    val write: PendingWrite,
    val previous: WeekGrade,
    val resulting: WeekGrade,
    /** وصف عربي يُعرض ويُنطق للتأكيد، بالخانات والمجموع. */
    val description: String
) {
    val isDelete: Boolean get() = write.isDelete
}

/** تقرير نتيجة حفظ استيراد ملف، بعد تأكيد المستخدم الصريح فقط. */
data class ImportSaveReport(
    val newStudents: Int = 0,
    val matchedStudents: Int = 0,
    /** أسابيع درجات حُفظت فعلًا (خانات أو مجموع أو غياب). */
    val gradeWeeksSaved: Int = 0,
    /** أسطر/أسابيع تُخطيت مع سببها (غامض، خطأ، أسبوع غير مسموح...). */
    val skipped: List<String> = emptyList(),
    /** ملاحظات لا تمنع الحفظ (مجموع مكتوب أُهمل لصالح الخانات...). */
    val notes: List<String> = emptyList()
)

/**
 * حالة شاشة استيراد CSV/XLSX: معاينة فقط حتى التأكيد الصريح.
 * [classId] الفصل الذي عُويّن الملف ضده؛ تغيير الفصل يلغي المعاينة.
 */
data class ImportUiState(
    val classId: Long? = null,
    val fileName: String? = null,
    val preview: ImportPreview? = null,
    /** أسبوع البداية للأعمدة بلا رقم أسبوع (يُعاد التحليل عند تغييره). */
    val defaultWeek: Int? = null,
    val sheetName: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val report: ImportSaveReport? = null
)

/**
 * حالة شاشة أسماء الصورة: جلسة مراجعة فقط، بلا أي حفظ تلقائي.
 * [imagePath] نسخة الكاش المؤقتة؛ تُحذف بعد الحفظ أو الإلغاء.
 */
data class PhotoNamesUiState(
    val classId: Long? = null,
    val imagePath: String? = null,
    val session: NameReviewSession? = null,
    val busy: Boolean = false,
    /** فشل OCR أو تنبيه: المسار اليدوي/اللصق مفتوح دائمًا بعده. */
    val error: String? = null,
    val report: String? = null
)

/** حذف فصل ينتظر تأكيدًا مزدوجًا: step=1 أول، step=2 نهائي. لا حذف صامت أبدًا. */
data class PendingClassDeletion(
    val classId: Long,
    val className: String,
    val studentCount: Int,
    val step: Int = 1
)

/** رسالة نتيجة أمر: نص عربي + خطوة تالية مقترحة. */
data class CommandFeedback(
    val title: String,
    val detail: String = "",
    val nextStep: String = "",
    val isError: Boolean = false
)

/** حالة الواجهة الواحدة التي يملكها RasdViewModel. */
data class UiState(
    val screen: Screen = Screen.Home,
    val loading: Boolean = true,
    val classes: List<ClassInfo> = emptyList(),
    val selectedClassId: Long? = null,
    val students: List<Student> = emptyList(),
    /** طلاب محذوفون من الكشف النشط (معطّلون بدرجاتهم، قابلون للاسترجاع). */
    val inactiveStudents: List<Student> = emptyList(),
    /** studentId ← (week ← أسبوع بثلاث خانات) للفصل المختار. */
    val weekGrades: Map<String, Map<Int, WeekGrade>> = emptyMap(),
    val settings: AppSettings = AppSettings(),
    /**
     * الأسابيع المسموح الرصد فيها، قابلة للتعديل من الإعدادات.
     * الافتراضي AllowedWeeks.weeks، والمتوسط على عددها الحالي.
     * درجات أسبوع محذوف من القائمة تبقى محفوظة ومستبعدة من المتوسط/التصدير.
     */
    val allowedWeeks: List<Int> = AllowedWeeks.weeks,
    /**
     * المقسوم عليه اليدوي للمتوسط، مستقل تمامًا عن قائمة الأسابيع.
     * null = تلقائي (عدد الأسابيع المسموحة الحالي، الافتراضي)،
     * وقيمة موجبة = المتوسط هو المجموع ÷ هذه القيمة مهما تغيّرت القائمة.
     * مصدره SettingsEntity.divisorOverride عبر observeSettings.
     */
    val divisorOverride: Int? = null,
    /**
     * طريقة تقريب عرض/نطق المتوسط فقط (دقيق/أقرب نص/صحيح)؛
     * لا تغيّر أي قيمة محسوبة أو مخزنة. مصدرها SettingsEntity.averageRounding.
     */
    val averageRounding: AverageRounding = AverageRounding.EXACT,
    /**
     * متوسطات معدّلة يدويًا: studentId (نصي كما في [Student.id]) ← القيمة.
     * غياب الطالب من الخريطة = متوسطه المحسوب. تُقرأ من
     * AverageOverrideDao.observeByClass لطلاب الفصل المختار.
     */
    val averageOverrides: Map<String, Double> = emptyMap(),
    val trash: List<TrashItem> = emptyList(),
    val editLog: List<EditLogEntry> = emptyList(),

    // الصوت والإدخال
    val micPermissionGranted: Boolean? = null, // null = لم يُطلب بعد
    val keyboardMode: Boolean = false,         // بديل كيبورد عند الرفض/غياب المحرك
    val isRecording: Boolean = false,
    val isTranscribing: Boolean = false,
    val voiceEngineReady: Boolean = false,
    val voiceEngineError: String? = null,
    val micLevel: Float = 0f,
    val voiceDiagnostics: String = "",
    val lastCommandText: String = "",
    val lastParseResult: ParseResult? = null,
    val feedback: CommandFeedback? = null,
    val pendingAction: PendingAction? = null,
    val pendingClassDeletion: PendingClassDeletion? = null,
    /** بحث طالب صوتي/مكتوب يفلتر قائمة الطلاب فورًا. */
    val studentSearchQuery: String = "",

    // الإملاء وTTS
    val dictation: DictationState = DictationState(),
    val dictationMessage: String? = null,
    val ttsArabicAvailable: Boolean? = null, // null = لم يُفحص بعد
    val isSpeaking: Boolean = false,

    // استيراد ملف وأسماء صورة (معاينة/مراجعة، بلا حفظ تلقائي)
    val importState: ImportUiState = ImportUiState(),
    val photoState: PhotoNamesUiState = PhotoNamesUiState(),

    // عام
    val message: String? = null,
    val busy: Boolean = false
) {
    val selectedClass: ClassInfo? get() = classes.firstOrNull { it.id == selectedClassId }
    val currentWeek: Int get() = selectedClass?.currentWeek ?: settings.currentWeek
    val maxScore: Double get() = selectedClass?.maxScore ?: settings.maxScore

    /** أسبوع طالب كاملًا بثلاث خاناته (بلا صف = غير مرصود). */
    fun weekGradeOf(studentId: String, week: Int): WeekGrade =
        weekGrades[studentId]?.get(week) ?: WeekGrade.UNRECORDED

    /** حالة الأسبوع بالمجموع فقط، للعروض المختصرة. */
    fun gradeOf(studentId: String, week: Int): GradeState =
        weekGradeOf(studentId, week).toGradeState()

    /** أسابيع طالب بخاناتها في الأسابيع المسموحة بس (المحذوف مستبعد). */
    fun allowedWeekGradesOf(studentId: String): Map<Int, WeekGrade> =
        (weekGrades[studentId] ?: emptyMap()).filterKeys { it in allowedWeeks }

    /** درجات طالب بالمجموع في الأسابيع المسموحة بس (للتصدير المتوافق). */
    fun allowedGradesOf(studentId: String): Map<Int, GradeState> =
        allowedWeekGradesOf(studentId).mapValues { (_, weekGrade) ->
            weekGrade.toGradeState()
        }

    /** المقسوم عليه الفعلي للمتوسط: اليدوي إن ضُبط، وإلا عدد الأسابيع المسموحة. */
    val effectiveDivisor: Int
        get() = divisorOverride?.takeIf { it > 0 } ?: allowedWeeks.size

    /** المتوسط المحسوب من الدرجات بالمقسوم الفعلي (بلا override يدوي). */
    fun computedAverageOf(studentId: String): AverageResult =
        AverageCalculator.computeWeekGrades(
            allowedWeekGradesOf(studentId), allowedWeeks, effectiveDivisor
        )

    /** المتوسط المعدّل يدويًا لطالب، أو null إن كان على المحسوب. */
    fun averageOverrideOf(studentId: String): Double? = averageOverrides[studentId]

    fun isAverageOverridden(studentId: String): Boolean =
        averageOverrides.containsKey(studentId)

    /** المتوسط الفعلي المعروض/المنطوق/المصدَّر: اليدوي يسبق المحسوب. */
    fun effectiveAverageOf(studentId: String): Double =
        averageOverrideOf(studentId) ?: computedAverageOf(studentId).average

    /** عدد الدرجات النشطة (مرصود/غياب) في أسبوع، لتنبيه الحذف. */
    fun weekGradeCount(week: Int): Int = weekGrades.values.count { byWeek ->
        byWeek[week]?.isObserved == true
    }
}

/** أحداث لحظية للواجهة (Snackbar التراجع ٣٠ ثانية). */
sealed class UiEvent {
    data class ShowUndo(val message: String) : UiEvent()
    data class ShowMessage(val message: String) : UiEvent()
}
