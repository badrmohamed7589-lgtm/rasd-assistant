package com.rasd.assistant.ui

import com.rasd.assistant.domain.AllowedWeeks
import com.rasd.assistant.domain.AverageCalculator
import com.rasd.assistant.domain.AverageResult
import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.DictationState
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.ParseResult
import com.rasd.assistant.domain.Student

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
    val state: GradeState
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
}

/**
 * عملية كتابة تنتظر تأكيدًا صريحًا (أيوه/لأ) قبل أي حفظ/تعديل/مسح.
 * لا تُنفَّذ أبدًا قبل confirmPending().
 */
data class PendingAction(
    val studentId: String,
    val studentName: String,
    val week: Int,
    val newState: GradeState,
    val previousState: GradeState,
    /** وصف عربي يُعرض ويُنطق للتأكيد. */
    val description: String,
    val isDelete: Boolean = false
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
    /** studentId ← (week ← حالة الدرجة) للفصل المختار. */
    val grades: Map<String, Map<Int, GradeState>> = emptyMap(),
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
    val lastCommandText: String = "",
    val lastParseResult: ParseResult? = null,
    val feedback: CommandFeedback? = null,
    val pendingAction: PendingAction? = null,

    // الإملاء وTTS
    val dictation: DictationState = DictationState(),
    val dictationMessage: String? = null,
    val ttsArabicAvailable: Boolean? = null, // null = لم يُفحص بعد
    val isSpeaking: Boolean = false,

    // عام
    val message: String? = null,
    val busy: Boolean = false
) {
    val selectedClass: ClassInfo? get() = classes.firstOrNull { it.id == selectedClassId }
    val currentWeek: Int get() = selectedClass?.currentWeek ?: settings.currentWeek
    val maxScore: Double get() = selectedClass?.maxScore ?: settings.maxScore

    fun gradeOf(studentId: String, week: Int): GradeState =
        grades[studentId]?.get(week) ?: GradeState.Unrecorded

    /** درجات طالب في الأسابيع المسموحة بس (المحذوف من القائمة مستبعد). */
    fun allowedGradesOf(studentId: String): Map<Int, GradeState> =
        (grades[studentId] ?: emptyMap()).filterKeys { it in allowedWeeks }

    /** المقسوم عليه الفعلي للمتوسط: اليدوي إن ضُبط، وإلا عدد الأسابيع المسموحة. */
    val effectiveDivisor: Int
        get() = divisorOverride?.takeIf { it > 0 } ?: allowedWeeks.size

    /** المتوسط المحسوب من الدرجات بالمقسوم الفعلي (بلا override يدوي). */
    fun computedAverageOf(studentId: String): AverageResult =
        AverageCalculator.compute(allowedGradesOf(studentId), allowedWeeks, effectiveDivisor)

    /** المتوسط المعدّل يدويًا لطالب، أو null إن كان على المحسوب. */
    fun averageOverrideOf(studentId: String): Double? = averageOverrides[studentId]

    fun isAverageOverridden(studentId: String): Boolean =
        averageOverrides.containsKey(studentId)

    /** المتوسط الفعلي المعروض/المنطوق/المصدَّر: اليدوي يسبق المحسوب. */
    fun effectiveAverageOf(studentId: String): Double =
        averageOverrideOf(studentId) ?: computedAverageOf(studentId).average

    /** عدد الدرجات النشطة (مرصود/غياب) في أسبوع، لتنبيه الحذف. */
    fun weekGradeCount(week: Int): Int = grades.values.count { byWeek ->
        val state = byWeek[week]
        state is GradeState.Recorded || state is GradeState.Absent
    }
}

/** أحداث لحظية للواجهة (Snackbar التراجع ٣٠ ثانية). */
sealed class UiEvent {
    data class ShowUndo(val message: String) : UiEvent()
    data class ShowMessage(val message: String) : UiEvent()
}
