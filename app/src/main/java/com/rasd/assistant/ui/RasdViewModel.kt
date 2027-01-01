package com.rasd.assistant.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rasd.assistant.RasdApplication
import com.rasd.assistant.data.RasdDatabase
import androidx.room.withTransaction
import com.rasd.assistant.data.AverageOverrideEntity
import com.rasd.assistant.data.ClassEntity
import com.rasd.assistant.data.EditLogEntity
import com.rasd.assistant.data.EditOp
import com.rasd.assistant.data.GradeEntity
import com.rasd.assistant.data.RasdRepository
import com.rasd.assistant.data.StudentEntity
import com.rasd.assistant.data.UndoResult
import com.rasd.assistant.data.WriteResult
import com.rasd.assistant.data.splitAliases
import com.rasd.assistant.data.toDomain
import com.rasd.assistant.data.toWeekGrade
import com.rasd.assistant.domain.AllowedWeeks
import com.rasd.assistant.domain.AppCommand
import com.rasd.assistant.domain.AppCommandParser
import com.rasd.assistant.domain.AppDestination
import com.rasd.assistant.domain.ClassRef
import com.rasd.assistant.domain.ExportKind
import com.rasd.assistant.domain.ArabicNumbers
import com.rasd.assistant.domain.ArabicText
import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.CommandParser
import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.DictationEffect
import com.rasd.assistant.domain.DictationEvent
import com.rasd.assistant.domain.DictationMachine
import com.rasd.assistant.domain.DictationStateKind
import com.rasd.assistant.domain.EditValue
import com.rasd.assistant.domain.GradeComponent
import com.rasd.assistant.domain.GradeInvalidReason
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.GradeValidation
import com.rasd.assistant.domain.ParseResult
import com.rasd.assistant.domain.ParserContext
import com.rasd.assistant.domain.Student
import com.rasd.assistant.domain.Target
import com.rasd.assistant.domain.WeekGrade
import com.rasd.assistant.domain.WeeksConfig
import com.rasd.assistant.domain.formatGrade
import com.rasd.assistant.domain.validateComponent
import com.rasd.assistant.domain.validateGrade
import com.rasd.assistant.export.BackupClass
import com.rasd.assistant.export.BackupData
import com.rasd.assistant.export.BackupGrade
import com.rasd.assistant.export.BackupImportMode
import com.rasd.assistant.export.BackupManager
import com.rasd.assistant.export.BackupStudent
import com.rasd.assistant.export.ClassExportData
import com.rasd.assistant.export.CsvExporter
import com.rasd.assistant.export.PdfExporter
import com.rasd.assistant.export.ShareHelper
import com.rasd.assistant.export.StudentExportData
import com.rasd.assistant.export.XlsxExporter
import com.rasd.assistant.importer.GradeImportParser
import com.rasd.assistant.importer.ImportIssueSeverity
import com.rasd.assistant.importer.ImportOptions
import com.rasd.assistant.importer.WeekGrades as ImportWeekGrades
import com.rasd.assistant.importer.NameImportMatch
import com.rasd.assistant.ocr.NameReviewSession
import com.rasd.assistant.ocr.OcrImageRef
import com.rasd.assistant.ocr.OcrOutcome
import com.rasd.assistant.ocr.TesseractOcrEngine
import com.rasd.assistant.voice.AudioRecorder
import com.rasd.assistant.voice.SpeechEngine
import com.rasd.assistant.voice.SpeechResult
import com.rasd.assistant.voice.VoiceDiagnostics
import com.rasd.assistant.voice.WhisperEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * ViewModel واحد بحالة واحدة [UiState].
 *
 * العقود الفعلية المستخدمة (طُوبقت مع data/export بعد ظهورهما بالتوازي):
 * - RasdApplication.repository / RasdRepository(RasdDatabase.getInstance(context))
 * - ensureSeeded, purgeExpiredTrash, observeClasses/Settings/Trash,
 *   observeStudents, observeGrades, observeEditLog, setActiveClass,
 *   updateClass, updateSettings, addStudent, addStudentsBulk,
 *   setStudentActive, recordGrade, recordComponents, recordComponent,
 *   recordAbsence, deleteGrade, restoreGradeById, undoLast, undoStack,
 *   observeWeekGrades (خانات تقييم20/واجب10/مواظبة10 ومجموع تلقائي).
 * - الاستيراد: GradeImportParser.parse معاينة فقط، والحفظ بعد تأكيد
 *   صريح (جديد بالترتيب، مطابق بلا تخمين، غامض/خطأ يُتخطى ويُبلَّغ).
 * - الصور: TesseractOcrEngine في خيط خلفي على نسخة كاش، ومراجعة
 *   NameReviewSession، والحفظ addStudentsBulk بعد تأكيد صريح فقط.
 * - التصدير: CsvExporter/XlsxExporter/PdfExporter على ClassExportData،
 *   وShareHelper للمشاركة/الحفظ، وBackupManager للنسخ الاحتياطي.
 *
 * فجوات تكامل موثقة: المستودع لا يوفر renameStudent ولا applyBackup،
 * فتتم إعادة التسمية وحفظ الاستعادة عبر DAOs مباشرة هنا مؤقتًا،
 * ويُفضّل نقلهما للمستودع. حذف الطالب = تعطيل (active=false) بدرجاته
 * محفوظة وقابل للاسترجاع من قائمة الطلاب؛ سلة ٣٠ يومًا للدرجات الممسوحة.
 * «آخر درجة» تُتتبع في الجلسة مع بديل من undoStack.
 *
 * الأسابيع المسموحة قابلة للتعديل (قرار بدر) وتُحفظ في
 * SettingsEntity.allowedWeeksCsv عبر Repository.setAllowedWeeks/
 * observeSettings (نُقلت من SharedPreferences مع ترحيل لمرة واحدة
 * لأي قائمة قديمة محفوظة هناك). درجات أسبوع محذوف تبقى في القاعدة
 * وتُستبعد من المتوسط والتصدير حتى يُعاد الأسبوع.
 *
 * «المتوسط كله قابل للتعديل» (قرار بدر):
 * - المقسوم عليه مستقل عن قائمة الأسابيع: UiState.divisorOverride
 *   (null = تلقائي بعدد الأسابيع) عبر Repository.setDivisorOverride،
 *   وكل متوسطات الواجهة/الإملاء/التصدير بالمقسوم الفعلي.
 * - متوسط طالب يدويًا: Repository.setAverageOverride(studentId, value?)
 *   يُسجَّل في EditLog (AVERAGE_OVERRIDE) ويُلغى بـnull؛ يُقرأ حيًا من
 *   Repository.observeAverageOverrides ويسبق المحسوب مميزًا بشارة.
 * - تقريب العرض/النطق: AverageRounding (EXACT/HALF/INTEGER) عبر
 *   Repository.setAverageRounding وdomain.formatAverage/roundedAverage،
 *   للعرض والنطق فقط دون مساس بالمخزّن.
 */
class RasdViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val database: RasdDatabase =
        (application as? RasdApplication)?.database
            ?: RasdDatabase.getInstance(appContext)
    private val repository: RasdRepository =
        (application as? RasdApplication)?.repository ?: RasdRepository(database)

    private var classEntities: List<ClassEntity> = emptyList()
    private var lastWrittenEntry: GradeEntry? = null

    // بايتات ملف الاستيراد الحالي لإعادة التحليل (ورقة/أسبوع بداية آخر)
    // دون إعادة اختيار الملف؛ المعاينة نفسها في UiState.importState.
    private var importBytes: ByteArray? = null
    private var importFileName: String? = null

    // محرك OCR يُنشأ عند أول صورة فقط (بيانات اللغة تُنسخ عند أول نداء).
    private var ocrEngine: TesseractOcrEngine? = null

    private val tts = TtsSpeaker(appContext)
    private val recorder = AudioRecorder(appContext)
    private fun diag(msg: String) {
        VoiceDiagnostics.log(appContext, msg)
        _state.update { it.copy(voiceDiagnostics = VoiceDiagnostics.read(appContext)) }
    }
    private var speechEngine: SpeechEngine? = null
    private var engineLoadJob: Job? = null
    private var dictationListenJob: Job? = null
    private var speakWatchdogJob: Job? = null

    private enum class RecordingPurpose { COMMAND, DICTATION }
    private var recordingPurpose = RecordingPurpose.COMMAND

    // ترحيل لمرة واحدة: الأسابيع كانت في SharedPreferences قبل نقلها
    // إلى SettingsEntity؛ أي قائمة قديمة هناك تُدفع للمستودع ثم تُمحى.
    private val uiPrefs =
        appContext.getSharedPreferences("rasd_ui_prefs", android.content.Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        UiState(
            allowedWeeks = WeeksConfig.parse(
                uiPrefs.getString("allowed_weeks", null)
            ).weeks
        )
    )

    /** حفظ قائمة الأسابيع في SettingsEntity عبر المستودع، مع تراجع عند الفشل. */
    private fun persistAllowedWeeks(weeks: List<Int>, previous: List<Int>) {
        viewModelScope.launch {
            runCatching { repository.setAllowedWeeks(weeks) }
                .onFailure {
                    _state.update { s -> s.copy(allowedWeeks = previous) }
                    showMessage("حفظ الأسابيع المسموحة فشل: ${it.message}")
                }
        }
    }

    /** وصف المقسوم الفعلي بعد تغيير قائمة الأسابيع (يدوي مستقل أو تلقائي). */
    private fun divisorAfterWeeksChange(weeks: List<Int>): String =
        _state.value.divisorOverride?.takeIf { it > 0 }?.let {
            "المقسوم عليه اليدوي ثابت ÷$it ومش هيتغير بتغيير الأسابيع."
        } ?: "المتوسط بقى ÷${weeks.size} (عدد الأسابيع المسموحة)."

    /** إضافة أسبوع مسموح (١–٥٢)، مرتبًا وبلا تكرار. */
    fun addAllowedWeek(week: Int) {
        val current = _state.value.allowedWeeks
        when {
            week !in 1..52 -> showMessage("رقم الأسبوع لازم يكون من ١ لحد ٥٢.")
            week in current -> showMessage("الأسبوع $week مسموح أصلًا.")
            else -> {
                val updated = (current + week).sorted()
                _state.update { it.copy(allowedWeeks = updated) }
                persistAllowedWeeks(updated, current)
                showMessage(
                    "اتضاف الأسبوع $week للأسابيع المسموحة. " +
                        divisorAfterWeeksChange(updated)
                )
            }
        }
    }

    /**
     * حذف أسبوع من المسموحة: درجاته لا تُمسح، تُستبعد من المتوسط والتصدير
     * وتعود لو أُعيد الأسبوع. التأكيد عند وجود درجات في الواجهة.
     */
    fun removeAllowedWeek(week: Int) {
        val current = _state.value.allowedWeeks
        if (week !in current) return
        if (current.size <= 1) {
            showMessage("لازم يفضل أسبوع مسموح واحد على الأقل.")
            return
        }
        val updated = current - week
        val wasCurrent = _state.value.currentWeek == week
        _state.update { it.copy(allowedWeeks = updated) }
        persistAllowedWeeks(updated, current)
        if (wasCurrent) setCurrentWeek(updated.first())
        showMessage(
            "اتشال الأسبوع $week من المسموحة. درجاته محفوظة ومستبعدة من " +
                "المتوسط والتصدير، وترجع لو ضفته تاني. " +
                divisorAfterWeeksChange(updated)
        )
    }

    fun resetAllowedWeeks() {
        val previous = _state.value.allowedWeeks
        _state.update { it.copy(allowedWeeks = AllowedWeeks.weeks) }
        persistAllowedWeeks(AllowedWeeks.weeks, previous)
        if (_state.value.currentWeek !in AllowedWeeks.weeks) {
            setCurrentWeek(AllowedWeeks.weeks.first())
        }
        showMessage("رجعت الأسابيع المسموحة للافتراضي: ${AllowedWeeks.weeks.joinToString("، ")}")
    }
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    init {
        // حالة الإذن الحقيقية من النظام، لا افتراض أنها لم تُطلب.
        _state.update {
            it.copy(
                micPermissionGranted = recorder.hasPermission(),
                voiceDiagnostics = VoiceDiagnostics.read(appContext)
            )
        }
        diag("بدء التطبيق: إذن الميكروفون=${recorder.hasPermission()}")
        if (recorder.hasPermission()) ensureSpeechEngine()
        tts.onReadyChanged = { available ->
            _state.update { it.copy(ttsArabicAvailable = available) }
        }
        viewModelScope.launch {
            runCatching { repository.ensureSeeded() }
            // ترحيل قائمة أسابيع قديمة من SharedPreferences إلى الإعدادات.
            uiPrefs.getString("allowed_weeks", null)?.let { legacy ->
                runCatching {
                    repository.setAllowedWeeks(WeeksConfig.parse(legacy).weeks)
                }.onSuccess {
                    uiPrefs.edit().remove("allowed_weeks").apply()
                }
            }
            runCatching { repository.purgeExpiredTrash() }
        }
        viewModelScope.launch {
            repository.observeClasses().collect { entities ->
                classEntities = entities
                val classes = entities.map {
                    ClassInfo(it.id, it.name, it.maxScore, it.currentWeek)
                }
                _state.update { s ->
                    s.copy(
                        classes = classes,
                        selectedClassId = s.selectedClassId
                            ?.takeIf { id -> classes.any { it.id == id } }
                            ?: classes.firstOrNull()?.id,
                        loading = false
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.observeSettings().collect { entity ->
                if (entity != null) {
                    _state.update { s ->
                        s.copy(
                            settings = s.settings.copy(
                                dictationSpeed = entity.dictationSpeed,
                                ttsEnabled = entity.ttsEnabled,
                                ttsRate = entity.dictationSpeed
                            ),
                            allowedWeeks = WeeksConfig.parse(entity.allowedWeeksCsv).weeks,
                            divisorOverride = entity.divisorOverride
                                ?.takeIf { it > 0 },
                            averageRounding = AverageRounding.fromName(
                                entity.averageRounding
                            ),
                            selectedClassId = s.selectedClassId ?: entity.activeClassId
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            repository.observeTrash().collect { rows ->
                val trash = rows.map { row ->
                    val deletedAt = row.grade.deletedAt ?: 0L
                    TrashItem(
                        id = row.grade.id,
                        description = "درجة الأسبوع ${row.grade.week}: " +
                            weekGradeText(row.grade.toWeekGrade()),
                        studentName = row.studentName,
                        className = row.className,
                        deletedAtMillis = deletedAt
                    )
                }
                _state.update { it.copy(trash = trash) }
            }
        }
        // طلاب/درجات/سجل الفصل المختار فقط؛ التبديل يلغي الاشتراكات القديمة.
        viewModelScope.launch {
            _state.map { it.selectedClassId }.distinctUntilChanged().collectLatest { classId ->
                if (classId == null) return@collectLatest
                coroutineScope {
                    launch {
                        repository.observeStudents(classId).collect { entities ->
                            _state.update {
                                it.copy(
                                    students = entities.filter { e -> e.active }
                                        .map { e -> e.toDomain() },
                                    inactiveStudents = entities.filter { e -> !e.active }
                                        .map { e -> e.toDomain() }
                                )
                            }
                        }
                    }
                    launch {
                        // أسابيع بثلاث خانات حيّة من المستودع (observeWeekGrades).
                        repository.observeWeekGrades(classId).collect { byStudent ->
                            val weekGrades = byStudent.mapKeys { (id, _) ->
                                id.toString()
                            }
                            _state.update { it.copy(weekGrades = weekGrades) }
                        }
                    }
                    launch {
                        repository.observeAverageOverrides(classId).collect { overrides ->
                            _state.update {
                                it.copy(
                                    averageOverrides = overrides.mapKeys { (id, _) ->
                                        id.toString()
                                    }
                                )
                            }
                        }
                    }
                    launch {
                        repository.observeEditLog(classId).collect { entities ->
                            _state.update { s ->
                                s.copy(editLog = entities.map { it.toUiEntry(s) })
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onCleared() {
        dictationListenJob?.cancel()
        speakWatchdogJob?.cancel()
        runCatching { recorder.cancel() }
        tts.shutdown()
        speechEngine?.close()
        ocrEngine?.close()
        super.onCleared()
    }

    // ---------- تنقّل واختيار فصل ----------

    fun navigate(screen: Screen) {
        if (_state.value.screen == Screen.Dictation && screen != Screen.Dictation) {
            stopDictation()
        }
        _state.update { it.copy(screen = screen, message = null) }
    }

    fun selectClass(classId: Long) {
        stopDictation()
        viewModelScope.launch { runCatching { repository.setActiveClass(classId) } }
        // معاينة الاستيراد وجلسة الصورة مربوطتان بالفصل القديم: تُلغيان
        // (مع حذف صورة الكاش) حتى لا تُحفظ أسماء/درجات في فصل غلط.
        importBytes = null
        importFileName = null
        deletePhotoCache(_state.value.photoState.imagePath)
        _state.update {
            it.copy(
                selectedClassId = classId,
                students = emptyList(),
                weekGrades = emptyMap(),
                averageOverrides = emptyMap(),
                editLog = emptyList(),
                pendingAction = null,
                lastParseResult = null,
                feedback = null,
                importState = ImportUiState(),
                photoState = PhotoNamesUiState()
            )
        }
    }

    fun setCurrentWeek(week: Int) {
        if (week !in _state.value.allowedWeeks) return
        val entity = classEntities.firstOrNull { it.id == _state.value.selectedClassId }
            ?: return
        _state.update { s ->
            s.copy(
                settings = s.settings.copy(currentWeek = week),
                classes = s.classes.map {
                    if (it.id == entity.id) it.copy(currentWeek = week) else it
                }
            )
        }
        viewModelScope.launch {
            runCatching { repository.updateClass(entity.copy(currentWeek = week)) }
                .onFailure { showMessage("حفظ الأسبوع الحالي فشل: ${it.message}") }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    private fun showMessage(text: String) {
        _state.update { it.copy(message = text) }
        _events.tryEmit(UiEvent.ShowMessage(text))
    }

    // ---------- إذن الميكروفون والكيبورد ----------

    fun onMicPermissionResult(granted: Boolean) {
        _state.update {
            it.copy(
                micPermissionGranted = granted,
                keyboardMode = if (granted) it.keyboardMode else true,
                feedback = if (granted) it.feedback else CommandFeedback(
                    title = "إذن الميكروفون مرفوض",
                    detail = "مفيش مشكلة: اكتب الأمر في خانة الكيبورد، نفس النتيجة بالضبط.",
                    nextStep = "اكتب مثلًا: سجل أحمد الأسبوع ٥ تمنتاشر",
                    isError = true
                )
            )
        }
        if (granted) ensureSpeechEngine()
    }

    fun setKeyboardMode(enabled: Boolean) {
        _state.update { it.copy(keyboardMode = enabled) }
        if (!enabled) ensureSpeechEngine()
    }

    /** تحميل موديل whisper عند الحاجة فقط (أول استخدام للمايك). */
    private fun ensureSpeechEngine() {
        if (speechEngine != null || engineLoadJob?.isActive == true) return
        engineLoadJob = viewModelScope.launch {
            val engine = withContext(Dispatchers.IO) {
                // نسخة egy أولًا ثم lite؛ أيهما وُجد في assets.
                val candidates = listOf(
                    "models/small_egy_acft_q5_0.bin",
                    "models/ggml-base-q5_1.bin"
                )
                var loaded: SpeechEngine? = null
                for (path in candidates) {
                    val attempt = runCatching { WhisperEngine.fromAsset(appContext, path) }
                    attempt.onFailure { e ->
                        VoiceDiagnostics.log(
                            appContext,
                            "فشل تحميل موديل $path: ${e.javaClass.simpleName}: ${e.message}"
                        )
                    }
                    loaded = attempt.getOrNull()
                    if (loaded != null) {
                        VoiceDiagnostics.log(appContext, "حُمّل موديل الصوت: $path")
                        break
                    }
                }
                loaded
            }
            if (engine != null) {
                speechEngine = engine
                _state.update { it.copy(voiceEngineReady = true, voiceEngineError = null) }
            } else {
                _state.update {
                    it.copy(
                        voiceEngineReady = false,
                        keyboardMode = true,
                        voiceEngineError = "موديل الصوت فشل يتحمل على الجهاز ده (التفاصيل في سجل التشخيص تحت)؛ " +
                            "استخدم الكيبورد، نفس الأوامر ونفس التأكيد."
                    )
                }
            }
        }
    }

    // ---------- تسجيل push-to-talk ----------

    fun startRecording(purposeIsDictation: Boolean = false) {
        val s = _state.value
        if (s.isRecording || s.isTranscribing) return
        if (s.micPermissionGranted != true) {
            showMessage("محتاج إذن الميكروفون الأول، أو اكتب الأمر بالكيبورد.")
            return
        }
        if (s.isSpeaking) return // الميك مغلق أثناء النطق (half-duplex)
        ensureSpeechEngine()
        recordingPurpose =
            if (purposeIsDictation) RecordingPurpose.DICTATION else RecordingPurpose.COMMAND
        diag("بدء تسجيل")
        runCatching {
            recorder.start { level ->
                _state.update { it.copy(micLevel = level) }
            }
        }
            .onSuccess { diag("الميكروفون فتح"); _state.update { it.copy(isRecording = true, micLevel = 0f) } }
            .onFailure { e ->
                diag("فشل فتح الميكروفون: ${e.javaClass.simpleName}: ${e.message}")
                _state.update {
                    it.copy(
                        isRecording = false,
                        keyboardMode = true,
                        feedback = CommandFeedback(
                            title = "تعذر فتح الميكروفون",
                            detail = e.message ?: "خطأ غير معروف",
                            nextStep = "اكتب الأمر بالكيبورد بدل الصوت.",
                            isError = true
                        )
                    )
                }
            }
    }

    fun stopRecordingAndTranscribe() {
        if (!_state.value.isRecording) return
        dictationListenJob?.cancel()
        val pcm = runCatching { recorder.stop() }.getOrElse { FloatArray(0) }
        diag("وقف تسجيل: " + VoiceDiagnostics.stats(pcm))
        _state.update { it.copy(isRecording = false, isTranscribing = true, micLevel = 0f) }
        viewModelScope.launch {
            engineLoadJob?.join()
            val engine = speechEngine
            if (engine == null || pcm.isEmpty() || VoiceDiagnostics.isSilent(pcm)) {
                diag(
                    when {
                        pcm.isEmpty() -> "لا عينات صوتية"
                        VoiceDiagnostics.isSilent(pcm) -> "الصوت المسجل صامت تقريبًا"
                        else -> "محرك الصوت غير جاهز بعد انتظار التحميل"
                    }
                )
                _state.update {
                    it.copy(
                        isTranscribing = false,
                        keyboardMode = true,
                        feedback = CommandFeedback(
                            title = when {
                                pcm.isEmpty() || VoiceDiagnostics.isSilent(pcm) ->
                                    "مسمعتش صوتك"
                                else -> "محرك الصوت مش جاهز"
                            },
                            detail = when {
                                pcm.isEmpty() ->
                                    "التسجيل وقف قبل ما يلقط صوت. اضغط زر الكلام، اتكلم، وبعدين اضغطه تاني للإيقاف."
                                VoiceDiagnostics.isSilent(pcm) ->
                                    "الميكروفون فتح بس الصوت واصل ضعيف جدًا أو صامت. قرّب الموبايل واتكلم بصوت واضح، وشوف مؤشر مستوى الصوت بيتحرك."
                                else ->
                                    "الموديل لسه بيتحمل أو فشل تحميله. استنى ثواني وجرّب، والتفاصيل في سجل التشخيص."
                            },
                            nextStep = "اضغط المايك واتكلم، أو اكتب في خانة الكيبورد.",
                            isError = true
                        )
                    )
                }
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                engine.transcribe(pcm, AudioRecorder.SAMPLE_RATE)
            }
            _state.update { it.copy(isTranscribing = false) }
            diag(
                when (result) {
                    is SpeechResult.Success -> "نص مفهوم: «${result.text}»"
                    is SpeechResult.Failure -> "فشل تحويل: ${result.reason}"
                    SpeechResult.NeedsManualInput -> "المحرك طلب إدخالًا يدويًا"
                }
            )
            when (result) {
                is SpeechResult.Success -> {
                    if (recordingPurpose == RecordingPurpose.DICTATION) {
                        dictationVoiceCommand(result.text)
                    } else {
                        submitCommandText(result.text)
                    }
                }
                is SpeechResult.Failure -> _state.update {
                    it.copy(
                        feedback = CommandFeedback(
                            title = "مفهمتش الصوت",
                            detail = result.reason,
                            nextStep = "كرر الأمر ببطء، أو اكتبه بالكيبورد.",
                            isError = true
                        )
                    )
                }
                SpeechResult.NeedsManualInput -> _state.update {
                    it.copy(keyboardMode = true)
                }
            }
        }
    }

    /** نقرة تبدأ ونقرة توقف وتحوّل — أوضح من الضغط المطوّل. */
    fun toggleRecording(purposeIsDictation: Boolean = false) {
        if (_state.value.isRecording) stopRecordingAndTranscribe()
        else startRecording(purposeIsDictation)
    }

    fun cancelRecording() {
        dictationListenJob?.cancel()
        runCatching { recorder.cancel() }
        _state.update { it.copy(isRecording = false) }
    }

    // ---------- تحليل الأوامر وتنفيذها بعد التأكيد ----------

    /** نقطة دخول واحدة للصوت والكيبورد: نفس التحقق ونفس التأكيد. */
    fun submitCommandText(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        val s = _state.value
        // تأكيد حذف الفصل المزدوج له الأولوية، وبلا أي تنفيذ صامت.
        if (s.pendingClassDeletion != null) {
            val t = ArabicText.tokens(text)
            _state.update { it.copy(lastCommandText = text) }
            when {
                t.any { it in setOf("ايوه", "ايوا", "تمام", "موافق", "احذف", "امسح", "نهائيا", "نهائي") } ->
                    confirmClassDeletion()
                t.any { it in setOf("لا", "الغاء", "الغا", "بلاش", "وقف") } ->
                    rejectClassDeletion()
                else -> feedback(
                    "حذف الفصل مستني تأكيدك",
                    "قول «أيوه» للمتابعة أو «لأ» للإلغاء. مفيش حاجة اتحذفت.",
                    isError = true
                )
            }
            return
        }
        // أوامر التطبيق الشاملة قبل أوامر الدرجات (فتح/حذف فصل، تنقّل، إعدادات...)
        val appCommand = AppCommandParser.parse(
            text, s.classes.map { ClassRef(it.id, it.name) }
        )
        if (appCommand != null) {
            _state.update { it.copy(lastCommandText = text, lastParseResult = null) }
            handleAppCommand(appCommand)
            return
        }
        val context = ParserContext(
            students = s.students,
            currentWeek = s.currentWeek,
            maxScore = s.maxScore,
            awaitingConfirmation = s.pendingAction != null,
            // افتراض domain الموازي: ParserContext يحمل الأسابيع المسموحة الحالية.
            allowedWeeks = s.allowedWeeks
        )
        val result = CommandParser.parse(text, context)
        _state.update { it.copy(lastCommandText = text, lastParseResult = result) }
        handleParseResult(result)
    }


    // ---------- أوامر التطبيق الشاملة بالصوت/الكيبورد ----------

    private fun handleAppCommand(command: AppCommand) {
        when (command) {
            is AppCommand.Open -> {
                val screen = when (command.destination) {
                    AppDestination.HOME -> Screen.Home
                    AppDestination.STUDENTS -> Screen.Students
                    AppDestination.GRADES -> Screen.GradesGrid
                    AppDestination.DICTATION -> Screen.Dictation
                    AppDestination.TRASH -> Screen.Trash
                    AppDestination.EDIT_LOG -> Screen.EditLog
                    AppDestination.SETTINGS -> Screen.Settings
                    AppDestination.EXPORT -> Screen.Export
                    AppDestination.IMPORT -> Screen.Import
                    AppDestination.PHOTO -> Screen.PhotoNames
                    AppDestination.VOICE -> Screen.Voice(VoiceMode.GENERAL)
                }
                navigate(screen)
                feedback("تمام، فتحت الشاشة", "قول أمر جديد أو استخدم الأزرار.")
                speakIfEnabled("تمام")
            }
            is AppCommand.OpenClass -> {
                selectClass(command.classRef.id)
                navigate(Screen.Home)
                feedback(
                    "فتحت ${command.classRef.name}",
                    "قول: سجل درجة، أو متوسط طالب، أو ابدأ الإملاء."
                )
                speakIfEnabled("فتحت ${command.classRef.name}")
            }
            is AppCommand.AddClass -> viewModelScope.launch {
                runCatching { repository.createClass(command.name) }
                    .onSuccess { id ->
                        selectClass(id)
                        feedback("اتضاف فصل ${command.name}", "ضيف طلابه بالصوت أو من القائمة.")
                        speakIfEnabled("اتضاف الفصل")
                    }
                    .onFailure {
                        feedback("إضافة الفصل فشلت", it.message ?: "", isError = true)
                    }
            }
            is AppCommand.DeleteClass -> {
                if (_state.value.classes.size <= 1) {
                    feedback(
                        "مش هاحذف آخر فصل",
                        "لازم يفضل فصل واحد على الأقل.",
                        isError = true
                    )
                    return
                }
                val count = if (command.classRef.id == _state.value.selectedClassId) {
                    _state.value.students.size
                } else -1
                _state.update {
                    it.copy(
                        pendingAction = null,
                        pendingClassDeletion = PendingClassDeletion(
                            command.classRef.id, command.classRef.name, count, step = 1
                        ),
                        feedback = CommandFeedback(
                            title = "تأكيد أول: حذف ${command.classRef.name}؟",
                            detail = "الحذف نهائي للفصل وطلابه ودرجاته، " +
                                "وهيتعمل نسخة احتياطية داخل التطبيق قبل الحذف. " +
                                "لسه مفيش حاجة اتحذفت.",
                            nextStep = "قول «أيوه» أو اضغط تأكيد أول، و«لأ» للإلغاء.",
                            isError = true
                        )
                    )
                }
                speakIfEnabled("تأكيد أول: حذف ${command.classRef.name}؟ قول أيوه أو لأ")
            }
            is AppCommand.AddStudent -> {
                addStudent(command.name)
                feedback(
                    "بضيف ${command.name}",
                    "هيظهر في كشف الفصل الحالي بترتيبه."
                )
            }
            is AppCommand.SearchStudent -> {
                _state.update { it.copy(studentSearchQuery = command.query) }
                navigate(Screen.Students)
                feedback(
                    "بدور على «${command.query}»",
                    "النتائج مفلترة في قائمة الطلاب دلوقتي."
                )
            }
            AppCommand.StartDictation -> {
                navigate(Screen.Dictation)
                startDictation()
                feedback("بدأت إملاء المتوسطات", "قول: اللي بعده، كرر، قف، إنهاء.")
            }
            is AppCommand.Export -> {
                val format = when (command.kind) {
                    ExportKind.CSV -> ExportFormat.CSV
                    ExportKind.XLSX -> ExportFormat.XLSX
                    ExportKind.PDF -> ExportFormat.PDF
                }
                feedback(
                    "بجهز تصدير ${format.label}",
                    "هتفتح قائمة المشاركة تختار تبعته فين."
                )
                shareExport(format)
            }
            is AppCommand.SetCurrentWeek -> {
                if (command.week in _state.value.allowedWeeks) {
                    setCurrentWeek(command.week)
                    feedback("الأسبوع الحالي بقى ${command.week}", "قول أمر الرصد.")
                } else feedback(
                    "الأسبوع ${command.week} مش مسموح",
                    "ضيفه الأول: «ضيف أسبوع ${command.week}» أو من الإعدادات.",
                    isError = true
                )
            }
            is AppCommand.AddWeek -> addAllowedWeek(command.week)
            is AppCommand.RemoveWeek -> removeAllowedWeek(command.week)
            is AppCommand.SetDivisor -> {
                saveSettings(_state.value.settings, divisorOverride = command.divisor)
                feedback(
                    command.divisor?.let { "المقسوم عليه بقى ÷$it" }
                        ?: "المقسوم بقى تلقائي بعدد الأسابيع",
                    "المتوسطات اتحدثت فورًا."
                )
            }
            is AppCommand.SetRounding -> {
                saveSettings(_state.value.settings, averageRounding = command.rounding)
                feedback("تقريب المتوسط اتغير", "للعرض والنطق بس، القيم المخزنة زي ما هي.")
            }
            is AppCommand.AmbiguousClass -> feedback(
                "قصدك أي فصل؟",
                command.candidates.joinToString("، ") { it.name },
                "قول: احذف فصل أول، أو اسم الفصل كامل. مش هاخمّن.",
                isError = true
            )
            is AppCommand.ClassNotFound -> feedback(
                "ملقيتش ${command.raw}",
                _state.value.classes.joinToString("، ") { it.name },
                isError = true
            )
            is AppCommand.NeedName -> feedback(
                "ناقص ${command.what}",
                "قول الأمر كامل بالاسم.",
                isError = true
            )
        }
    }

    /** خطوة التأكيد: الأولى تنقل للنهائية، والثانية تحذف بعد نسخة احتياطية. */
    fun confirmClassDeletion() {
        val pending = _state.value.pendingClassDeletion ?: return
        if (pending.step == 1) {
            _state.update {
                it.copy(
                    pendingClassDeletion = pending.copy(step = 2),
                    feedback = CommandFeedback(
                        title = "تأكيد نهائي: حذف ${pending.className} نهائيًا؟",
                        detail = "دي آخر خطوة. هيتعمل نسخة احتياطية داخل التطبيق " +
                            "قبل الحذف، وبعدها الفصل وطلابه ودرجاته يروحوا.",
                        nextStep = "قول «أيوه احذف نهائيًا» أو اضغط الحذف النهائي، و«لأ» للإلغاء.",
                        isError = true
                    )
                )
            }
            speakIfEnabled("تأكيد نهائي، حذف ${pending.className}؟")
            return
        }
        _state.update { it.copy(pendingClassDeletion = null, busy = true) }
        viewModelScope.launch {
            runCatching {
                // نسخة احتياطية كاملة داخل التطبيق قبل أي حذف نهائي.
                val bytes = BackupManager.exportBackup(currentBackupData())
                val dir = File(appContext.filesDir, "backups").apply { mkdirs() }
                File(dir, "before-delete-class-${pending.classId}-${System.currentTimeMillis()}.rasd")
                    .writeBytes(bytes)
                check(repository.deleteClass(pending.classId)) { "الفصل مش موجود" }
            }.onSuccess {
                val remaining = _state.value.classes.firstOrNull { it.id != pending.classId }
                remaining?.let { selectClass(it.id) }
                navigate(Screen.Home)
                _state.update { it.copy(busy = false) }
                feedback(
                    "اتحذف ${pending.className}",
                    "اتعملت نسخة احتياطية داخل التطبيق قبل الحذف تقدر تسترجع منها."
                )
                speakIfEnabled("اتحذف الفصل")
            }.onFailure { e ->
                _state.update { it.copy(busy = false) }
                feedback(
                    "الحذف ما تمش، بياناتك زي ما هي",
                    e.message ?: "خطأ غير معروف",
                    isError = true
                )
            }
        }
    }

    fun rejectClassDeletion() {
        if (_state.value.pendingClassDeletion == null) return
        _state.update {
            it.copy(
                pendingClassDeletion = null,
                feedback = CommandFeedback(
                    title = "اتلغى حذف الفصل",
                    detail = "مفيش حاجة اتحذفت.",
                    nextStep = "قول أمر جديد."
                )
            )
        }
        speakIfEnabled("اتلغى")
    }

    fun setStudentSearchQuery(query: String) {
        _state.update { it.copy(studentSearchQuery = query) }
    }

    private fun handleParseResult(result: ParseResult) {
        when (result) {
            is ParseResult.Record -> {
                val student = result.student
                if (student == null) return needStudentsFirst(result.rawName)
                // خانات مذكورة تُدمج فوق الحالية، وبلا خانات مجموع صريح.
                val components = result.components
                preparePending(
                    student, result.week,
                    write = if (components != null) {
                        PendingWrite.Components(components)
                    } else {
                        PendingWrite.Total(result.value)
                    },
                    verb = if (components != null) "تسجيل خانات" else "تسجيل درجة"
                )
            }
            is ParseResult.RecordAbsence -> {
                val student = result.student
                if (student == null) return needStudentsFirst(result.rawName)
                preparePending(
                    student, result.week, PendingWrite.Absence,
                    verb = "تسجيل غياب"
                )
            }
            is ParseResult.Edit -> resolveTarget(result.target) { entry ->
                preparePending(
                    studentId = entry.studentId, studentName = entry.studentName,
                    week = entry.week,
                    write = editToWrite(
                        result.newValue, result.component, result.components
                    ),
                    verb = "تعديل"
                )
            }
            is ParseResult.Delete -> resolveTarget(result.target) { entry ->
                // خانة بعينها تُمسح وحدها، وبلا خانة الأسبوع كله للسلة.
                val component = result.component
                preparePending(
                    studentId = entry.studentId, studentName = entry.studentName,
                    week = entry.week,
                    write = if (component != null) {
                        PendingWrite.Component(component, null)
                    } else {
                        PendingWrite.DeleteWeek
                    },
                    verb = if (component != null) {
                        "مسح خانة ${component.shortName}"
                    } else {
                        "مسح"
                    }
                )
            }
            is ParseResult.Retrieve -> showRetrieve(result)
            is ParseResult.AverageQuery -> showAverage(result)
            ParseResult.Undo -> undoLast()
            ParseResult.Confirm -> {
                if (_state.value.pendingAction != null) confirmPending()
                else feedback("مفيش حاجة مستنية تأكيد", "قول أمر الأول، زي: سجل أحمد الأسبوع ٥ تمنتاشر")
            }
            ParseResult.Reject -> {
                if (_state.value.pendingAction != null) rejectPending()
                else feedback("تمام، مفيش حاجة اتنفذت", "قول أمر جديد لما تكون جاهز.")
            }
            is ParseResult.Correction -> {
                val pending = _state.value.pendingAction
                if (pending == null) {
                    feedback("مفيش عملية مستنية تصحيح", "قول الأمر كامل من الأول.", isError = true)
                } else {
                    val write = editToWrite(
                        result.newValue, result.component, result.components
                    )
                    val corrected = pending.copy(
                        write = write,
                        resulting = resultingWeekGrade(pending.previous, write)
                    )
                    val described = corrected.copy(
                        description = describePending(corrected, verb = "تصحيح")
                    )
                    _state.update { it.copy(pendingAction = described) }
                    speakIfEnabled(described.description)
                }
            }
            is ParseResult.NeedWeek -> feedback(
                title = "أسبوع كام؟",
                detail = "الأمر ناقصه الأسبوع، ومش هافترضه نيابة عنك في تعديل/مسح.",
                nextStep = "اختار الأسبوع من الأزرار تحت، أو قول الأمر تاني بالأسبوع."
            )
            is ParseResult.NeedStudent -> feedback(
                title = "طالب مين؟",
                detail = "الأمر ناقصه اسم الطالب.",
                nextStep = "اختار الطالب من القائمة تحت، أو قول الاسم في الأمر."
            )
            is ParseResult.NeedGrade -> feedback(
                title = "الدرجة كام؟",
                detail = result.component?.let { component ->
                    "الأمر ناقصه درجة ${component.arabicName} " +
                        "(من ${formatGrade(component.maxScore)})."
                } ?: "الأمر ناقصه الدرجة (أو غايب).",
                nextStep = "اكتب الدرجة تحت واضغط تنفيذ، أو قول الأمر كامل."
            )
            is ParseResult.Ambiguous -> feedback(
                title = "الاسم ده ينطبق على أكتر من طالب",
                detail = "«${result.rawName}» محتمل يكون: " +
                    result.candidates.joinToString("، ") { it.name },
                nextStep = "اختار الطالب الصح من الأزرار المرقمة تحت. مش هاخمّن.",
                isError = true
            )
            is ParseResult.NotFound -> feedback(
                title = "ملقيتش طالب بالاسم ده",
                detail = "«${result.rawName}» مش في كشف الفصل الحالي.",
                nextStep = "راجع الاسم، أو ضيف الطالب من شاشة قائمة الطلاب الأول.",
                isError = true
            )
            is ParseResult.InvalidWeek -> feedback(
                title = "الأسبوع ${result.week} مش من أسابيع الرصد",
                detail = "الأسابيع المسموحة بس: ${_state.value.allowedWeeks.joinToString("، ")}",
                nextStep = "قول الأمر تاني بأسبوع من القائمة دي.",
                isError = true
            )
            is ParseResult.InvalidGrade -> feedback(
                title = "درجة غير صالحة: ${formatGrade(result.value)}",
                detail = when (result.reason) {
                    GradeInvalidReason.OUT_OF_RANGE -> result.component?.let { component ->
                        "خانة ${component.arabicName} حدها من صفر لحد " +
                            "${formatGrade(component.maxScore)}. مش هاقصّها ولا أقرّبها."
                    } ?: (
                        "الدرجة لازم تكون من صفر لحد " +
                            "${formatGrade(_state.value.maxScore)} " +
                            "(النهاية العظمى). مش هاقصّها ولا أقرّبها."
                        )
                    GradeInvalidReason.NOT_HALF_STEP ->
                        "الدرجة لازم تكون برقم صحيح أو ونص (١٨ أو ١٨٫٥ مثلًا)."
                    GradeInvalidReason.NOT_A_NUMBER -> "دي مش درجة رقمية مفهومة."
                },
                nextStep = "قول الدرجة الصح تاني.",
                isError = true
            )
            is ParseResult.MassDeleteBlocked -> feedback(
                title = "المسح الجماعي محظور",
                detail = result.reason,
                nextStep = "امسح درجة واحدة واحدة بتأكيد، أو احذف طالب من قائمة الطلاب " +
                    "(بيروح السلة ٣٠ يوم).",
                isError = true
            )
            is ParseResult.Unknown -> feedback(
                title = "مفهمتش الأمر",
                detail = "«${result.text}»",
                nextStep = "جرّب: «سجل أحمد الأسبوع ٥ تمنتاشر» أو «متوسط أحمد» " +
                    "أو «هات درجة أحمد الأسبوع ٥».",
                isError = true
            )
        }
    }

    private fun feedback(
        title: String,
        nextStep: String,
        detail: String = "",
        isError: Boolean = false
    ) {
        _state.update {
            it.copy(feedback = CommandFeedback(title, detail, nextStep, isError))
        }
    }

    private fun needStudentsFirst(rawName: String) {
        feedback(
            title = "ضيف الطلاب الأول",
            detail = "سمعت اسم «$rawName» بس كشف الفصل فاضي أو الاسم مش مربوط بطالب.",
            nextStep = "افتح قائمة الطلاب وضيف الأسماء بالترتيب، وبعدين كرر الأمر.",
            isError = true
        )
    }

    /**
     * تحويل تعديل/تصحيح المحلل إلى كتابة خانات: عدة خانات معًا تغلب،
     * ودرجة خانة واحدة تحمل خانتها، ومسح مع خانة يمسحها وحدها،
     * وبلا خانة مجموع الأسبوع/غيابه/مسحه كله.
     */
    private fun editToWrite(
        newValue: EditValue,
        component: GradeComponent?,
        components: ComponentScores?
    ): PendingWrite = when {
        components != null -> PendingWrite.Components(components)
        newValue is EditValue.Score && newValue.component != null ->
            PendingWrite.Component(newValue.component, newValue.value)
        newValue is EditValue.Score && component != null ->
            PendingWrite.Component(component, newValue.value)
        newValue is EditValue.Score -> PendingWrite.Total(newValue.value)
        newValue == EditValue.Absence -> PendingWrite.Absence
        newValue == EditValue.Cleared && component != null ->
            PendingWrite.Component(component, null)
        else -> PendingWrite.DeleteWeek
    }

    private fun resolveTarget(target: Target, onResolved: (GradeEntry) -> Unit) {
        when (target) {
            is Target.Specific -> {
                val student = target.student
                if (student == null) {
                    needStudentsFirst(target.rawName)
                } else {
                    onResolved(
                        GradeEntry(
                            student.id, student.name, target.week,
                            _state.value.weekGradeOf(student.id, target.week)
                        )
                    )
                }
            }
            Target.Last -> {
                viewModelScope.launch {
                    val last = lastWrittenEntry ?: run {
                        val log = runCatching { repository.undoStack() }
                            .getOrNull()?.firstOrNull()
                        val studentId = log?.studentId
                        val week = log?.week
                        if (studentId == null || week == null) {
                            null
                        } else {
                            val name = _state.value.students
                                .firstOrNull { it.id == studentId.toString() }?.name
                                ?: runCatching { repository.getStudent(studentId) }
                                    .getOrNull()?.name
                                ?: "الطالب"
                            GradeEntry(
                                studentId.toString(), name, week,
                                _state.value.weekGradeOf(studentId.toString(), week)
                            )
                        }
                    }
                    if (last == null) {
                        feedback(
                            "مفيش درجة سابقة",
                            "سجل درجة الأول، وبعدين «امسحها» أو «خليها كذا» هتشتغل.",
                            isError = true
                        )
                    } else {
                        onResolved(last)
                    }
                }
            }
        }
    }

    private fun preparePending(
        student: Student,
        week: Int,
        write: PendingWrite,
        verb: String
    ) = preparePending(student.id, student.name, week, write, verb)

    private fun preparePending(
        studentId: String,
        studentName: String,
        week: Int,
        write: PendingWrite,
        verb: String
    ) {
        val previous = _state.value.weekGradeOf(studentId, week)
        val pending = PendingAction(
            studentId = studentId,
            studentName = studentName,
            week = week,
            write = write,
            previous = previous,
            resulting = resultingWeekGrade(previous, write),
            description = ""
        ).let { it.copy(description = describePending(it, verb)) }
        _state.update {
            it.copy(
                pendingAction = pending,
                feedback = CommandFeedback(
                    title = "فهمت الأمر — مستني تأكيدك",
                    detail = pending.description,
                    nextStep = "قول «أيوه» أو اضغط أيوه للحفظ، و«لأ» للإلغاء."
                )
            )
        }
        // تأكيد صوتي: نطق الوصف قبل أي حفظ.
        speakIfEnabled(pending.description + ". أأكد؟ قول أيوه أو لأ.")
    }

    /**
     * معاينة الأسبوع بعد الكتابة بنفس دلالات المستودع: الخانات المذكورة
     * تُدمج فوق الحالية، وفوق غياب/مسح/مجموع قديم تبدأ من المذكور فقط،
     * ومسح آخر خانة يجعل الأسبوع ممسوحًا، والمجموع الصريح بلا خانات.
     */
    private fun resultingWeekGrade(
        previous: WeekGrade,
        write: PendingWrite
    ): WeekGrade = when (write) {
        is PendingWrite.Components -> {
            val base = if (previous.isDeleted || previous.isAbsent ||
                previous.isLegacyTotalOnly
            ) {
                ComponentScores.EMPTY
            } else {
                previous.components
            }
            WeekGrade(components = base.mergedWith(write.components))
        }
        is PendingWrite.Component -> {
            val value = write.value
            if (value != null) {
                val base = if (previous.isDeleted || previous.isAbsent ||
                    previous.isLegacyTotalOnly
                ) {
                    ComponentScores.EMPTY
                } else {
                    previous.components
                }
                WeekGrade(components = base.with(write.component, value))
            } else {
                val remaining = previous.components.with(write.component, null)
                if (remaining.isEmpty) {
                    previous.copy(isDeleted = true)
                } else {
                    WeekGrade(components = remaining)
                }
            }
        }
        is PendingWrite.Total -> WeekGrade(legacyTotal = write.value)
        PendingWrite.Absence -> WeekGrade.ABSENT
        PendingWrite.DeleteWeek -> previous.copy(isDeleted = true)
    }

    /**
     * وصف التأكيد بالخانات والمجموع قبل/بعد، مع تنبيه صريح عند أي
     * استبدال: مجموع صريح فوق خانات، أو خانات فوق مجموع قديم/غياب.
     */
    private fun describePending(p: PendingAction, verb: String): String {
        val warnings = mutableListOf<String>()
        when (val write = p.write) {
            is PendingWrite.Components -> {
                if (p.previous.isLegacyTotalOnly) {
                    warnings += "هيستبدل المجموع القديم بلا خانات بالخانات " +
                        "المذكورة بس (القديم في سجل التعديلات وقابل للتراجع)"
                } else if (p.previous.isAbsent) {
                    warnings += "هيستبدل الغياب بالخانات المذكورة"
                } else if (!p.previous.components.isEmpty &&
                    write.components.presentCount <
                    GradeComponent.entries.size
                ) {
                    warnings += "الخانات غير المذكورة تفضل زي ما هي"
                }
            }
            is PendingWrite.Component -> {
                if (write.value == null) {
                    warnings += if (p.resulting.isDeleted) {
                        "دي آخر خانة مرصودة، فالأسبوع كله هيبقى غير مرصود " +
                            "وقيمته في السلة للاسترجاع"
                    } else {
                        "باقي خانات الأسبوع تفضل زي ما هي"
                    }
                } else if (p.previous.isLegacyTotalOnly) {
                    warnings += "هيستبدل المجموع القديم بلا خانات بخانة " +
                        "${write.component.shortName} بس (القديم في سجل " +
                        "التعديلات وقابل للتراجع)"
                } else if (p.previous.isAbsent) {
                    warnings += "هيستبدل الغياب بخانة ${write.component.shortName}"
                }
            }
            is PendingWrite.Total -> {
                if (!p.previous.components.isEmpty) {
                    warnings += "هيستبدل الخانات الحالية بمجموع بلا خانات " +
                        "(الخانات في سجل التعديلات وقابلة للتراجع)"
                } else if (p.previous.isAbsent) {
                    warnings += "هيستبدل الغياب بالمجموع ده"
                }
            }
            PendingWrite.Absence -> {
                if (p.previous.isObserved && !p.previous.isAbsent) {
                    warnings += "هيستبدل الدرجة الحالية بغياب"
                }
            }
            PendingWrite.DeleteWeek -> {
                warnings += "المسح ناعم: القيمة في السلة ٣٠ يوم للاسترجاع"
            }
        }
        val warningText = if (warnings.isEmpty()) {
            ""
        } else {
            " تنبيه: " + warnings.joinToString("؛ ") + "."
        }
        return "$verb: ${p.studentName}، الأسبوع ${p.week}: " +
            "من «${weekGradeText(p.previous)}» إلى " +
            "«${weekGradeText(p.resulting)}».$warningText"
    }

    /** التنفيذ الفعلي — لا يُستدعى إلا بعد تأكيد صريح. */
    fun confirmPending() {
        val s = _state.value
        val pending = s.pendingAction ?: return
        if (s.selectedClassId == null) return
        _state.update { it.copy(pendingAction = null, busy = true) }
        viewModelScope.launch {
            val studentIdLong = pending.studentId.toLongOrNull()
            runCatching {
                requireNotNull(studentIdLong) { "طالب غير محفوظ" }
                when (val write = pending.write) {
                    is PendingWrite.Components -> repository.recordComponents(
                        studentIdLong, pending.week, write.components
                    )
                    is PendingWrite.Component -> repository.recordComponent(
                        studentIdLong, pending.week, write.component, write.value
                    )
                    is PendingWrite.Total -> repository.recordGrade(
                        studentIdLong, pending.week, write.value
                    )
                    PendingWrite.Absence ->
                        repository.recordAbsence(studentIdLong, pending.week)
                    PendingWrite.DeleteWeek ->
                        repository.deleteGrade(studentIdLong, pending.week)
                }
            }.onSuccess { result ->
                if (result is WriteResult.NoChange) {
                    _state.update {
                        it.copy(
                            busy = false,
                            feedback = CommandFeedback(
                                title = "مفيش تغيير",
                                detail = result.reason,
                                nextStep = "القيمة دي موجودة أصلًا؛ قول أمر مختلف لو قصدك غيرها."
                            )
                        )
                    }
                    return@onSuccess
                }
                lastWrittenEntry = GradeEntry(
                    pending.studentId, pending.studentName, pending.week,
                    pending.resulting
                )
                _state.update {
                    it.copy(
                        busy = false,
                        lastParseResult = null,
                        feedback = CommandFeedback(
                            title = "اتحفظت",
                            detail = pending.description,
                            nextStep = "قول أمر جديد، أو تراجع خلال ٣٠ ثانية من الشريط تحت."
                        )
                    )
                }
                _events.tryEmit(UiEvent.ShowUndo("اتحفظ: ${pending.description}"))
                speakIfEnabled("اتحفظت")
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        busy = false,
                        feedback = CommandFeedback(
                            title = "الحفظ فشل، مفيش حاجة اتغيرت",
                            detail = e.message ?: "خطأ غير معروف",
                            nextStep = "كرر الأمر وحاول تاني.",
                            isError = true
                        )
                    )
                }
            }
        }
    }

    fun rejectPending() {
        if (_state.value.pendingAction == null) return
        _state.update {
            it.copy(
                pendingAction = null,
                lastParseResult = null,
                feedback = CommandFeedback(
                    title = "اتلغى، مفيش حاجة اتحفظت",
                    nextStep = "قول الأمر الصح لما تكون جاهز."
                )
            )
        }
        speakIfEnabled("اتلغى")
    }

    fun undoLast() {
        viewModelScope.launch {
            val done = runCatching { repository.undoLast() }.getOrNull() is UndoResult.Undone
            if (done) {
                feedback("اتتراجع عن آخر عملية", "قول أمر جديد أو راجع جدول الدرجات.")
                speakIfEnabled("اتتراجع")
            } else {
                feedback(
                    "مفيش حاجة تتراجع عنها",
                    "التراجع متاح ٣٠ ثانية بعد كل حفظ.",
                    isError = true
                )
            }
        }
    }

    // حل الأسئلة: إعادة تحليل الأمر الأصلي بعد إضافة الجزء الناقص
    // (المحلل لا يحتفظ بالقيمة داخل نتائج الأسئلة، فإعادة التحليل هي الطريق الآمن).

    fun resolveNeedWeek(week: Int) {
        val text = _state.value.lastCommandText
        if (text.isNotBlank()) submitCommandText("$text الأسبوع $week")
    }

    fun resolveAmbiguous(student: Student) {
        val text = _state.value.lastCommandText
        // الاسم الكامل في الآخر: الأطول يغلب في NameMatcher فيزول الالتباس.
        if (text.isNotBlank()) submitCommandText("$text ${student.name}")
    }

    fun resolveNeedStudent(student: Student) {
        val text = _state.value.lastCommandText
        if (text.isNotBlank()) submitCommandText("$text ${student.name}")
    }

    fun resolveNeedGrade(gradeText: String) {
        val text = _state.value.lastCommandText
        if (text.isNotBlank() && gradeText.isNotBlank()) {
            submitCommandText("$text ${gradeText.trim()}")
        }
    }

    private fun showRetrieve(result: ParseResult.Retrieve) {
        val student = result.student ?: return needStudentsFirst(result.rawName)
        val s = _state.value
        if (result.week != null) {
            val weekGrade = s.weekGradeOf(student.id, result.week)
            val component = result.component
            val detail = if (component != null) {
                "${componentText(component, weekGrade.components[component])}، " +
                    "والأسبوع كله: ${weekGradeText(weekGrade)}"
            } else {
                weekGradeText(weekGrade)
            }
            feedback(
                title = "${student.name} — الأسبوع ${result.week}: $detail",
                nextStep = "قول «متوسط ${student.name}» للمتوسط، أو أمر جديد."
            )
            speakIfEnabled("${student.name} الأسبوع ${result.week} $detail")
        } else {
            val avg = s.computedAverageOf(student.id)
            val override = s.averageOverrideOf(student.id)
            val current = s.weekGradeOf(student.id, s.currentWeek)
            feedback(
                title = "${student.name}: الأسبوع الحالي ${s.currentWeek} = " +
                    weekGradeText(current),
                detail = "المتوسط (÷${s.effectiveDivisor}) = " +
                    formatAverageDisplay(avg.average, s.averageRounding, override) +
                    (if (override != null) " (معدّل يدويًا)" else "") +
                    "، مرصود ${avg.observedCount} من " +
                    "${s.allowedWeeks.size} أسبوع مسموح.",
                nextStep = "حدد أسبوع في الأمر لدرجة أسبوع معين."
            )
        }
    }

    private fun showAverage(result: ParseResult.AverageQuery) {
        val student = result.student ?: return needStudentsFirst(result.rawName)
        val s = _state.value
        val avg = s.computedAverageOf(student.id)
        val override = s.averageOverrideOf(student.id)
        val effective = override ?: avg.average
        feedback(
            title = "متوسط ${student.name} = " +
                formatAverageDisplay(avg.average, s.averageRounding, override) +
                if (override != null) " (معدّل يدويًا)" else "",
            detail = "المجموع ${formatGrade(avg.sum)} ÷ ${s.effectiveDivisor}" +
                (if (s.divisorOverride != null) " (مقسوم يدوي)" else " أسبوع مسموح") +
                " = ${formatAverageDisplay(avg.average, s.averageRounding)} محسوبًا. " +
                "مرصود ${avg.recordedCount}، غياب ${avg.absentCount}، " +
                "غير مرصود ${avg.unrecordedCount}." +
                (avg.observedAverage?.let {
                    " متوسط المرصود بس = " +
                        formatAverageDisplay(it, s.averageRounding) + "."
                } ?: ""),
            nextStep = "قول أمر جديد، أو افتح إملاء المتوسطات للفصل كله."
        )
        speakIfEnabled(
            "متوسط ${student.name} " +
                ArabicNumbers.speakAverage(
                    spokenAverageValue(effective, s.averageRounding)
                )
        )
    }

    /** إدخال يدوي من جدول الدرجات (خانات/خانة/مجموع/غياب/مسح): نفس التأكيد. */
    fun prepareManualGrade(student: Student, week: Int, write: PendingWrite) {
        preparePending(student, week, write, verb = "إدخال يدوي")
    }

    // ---------- الطلاب ----------

    fun addStudent(name: String) {
        val classId = _state.value.selectedClassId ?: return
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            runCatching { repository.addStudent(classId, clean) }
                .onSuccess { showMessage("اتضاف: $clean") }
                .onFailure { showMessage("الإضافة فشلت: ${it.message}") }
        }
    }

    /** لصق أسماء متعددة الأسطر بالترتيب (ترتيب الكشف = ترتيب الإملاء). */
    fun addStudentsFromText(text: String) {
        val names = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        addStudents(names)
    }

    private fun addStudents(names: List<String>) {
        val classId = _state.value.selectedClassId ?: return
        if (names.isEmpty()) {
            showMessage("مفيش أسماء للإضافة.")
            return
        }
        viewModelScope.launch {
            runCatching { repository.addStudentsBulk(classId, names) }
                .onSuccess { ids -> showMessage("اتضاف ${ids.size} طالب بالترتيب.") }
                .onFailure { showMessage("الإضافة فشلت: ${it.message}") }
        }
    }


    // ---------- استيراد أسماء ودرجات من CSV/XLSX (معاينة ثم تأكيد) ----------

    /**
     * اختيار ملف عبر SAF: قراءة بايتاته وتحليله معاينة فقط
     * (GradeImportParser لا يحفظ شيئًا). الحفظ في [confirmImportSave]
     * بعد تأكيد صريح من شاشة الاستيراد، ولا حفظ تلقائي أبدًا.
     * المطابقة ضد النشطين وغير النشطين معًا حتى لا يُنشأ طالب مكرر
     * لمن هو محذوف من الكشف؛ صف غير النشط يُتخطى ويُبلَّغ عند الحفظ.
     */
    fun onImportFilePicked(uri: Uri) {
        val classId = _state.value.selectedClassId ?: return
        val chosenDefaultWeek = _state.value.importState.defaultWeek
            ?: _state.value.currentWeek
        _state.update {
            it.copy(
                importState = ImportUiState(
                    classId = classId,
                    defaultWeek = chosenDefaultWeek,
                    busy = true
                )
            )
        }
        viewModelScope.launch {
            runCatching {
                val (bytes, displayName) = withContext(Dispatchers.IO) {
                    val name = queryDisplayName(uri)
                    val data = appContext.contentResolver.openInputStream(uri)
                        ?.use { it.readBytes() }
                        ?: throw IllegalStateException("تعذر قراءة الملف المختار")
                    require(data.size <= MAX_IMPORT_BYTES) {
                        "الملف كبير أكثر من اللازم (الحد ٢٠ ميجا)؛ " +
                            "راجع إن ده ملف الكشف الصح"
                    }
                    data to name
                }
                importBytes = bytes
                importFileName = displayName
                parseImportPreview(
                    defaultWeek = chosenDefaultWeek,
                    sheetName = null
                )
            }.onFailure { e ->
                importBytes = null
                importFileName = null
                _state.update {
                    it.copy(
                        importState = ImportUiState(
                            classId = classId,
                            error = "قراءة الملف فشلت: ${e.message}"
                        )
                    )
                }
            }
        }
    }

    /** إعادة تحليل نفس الملف بأسبوع بداية أو ورقة أخرى، بلا إعادة اختيار. */
    fun reparseImport(defaultWeek: Int? = null, sheetName: String? = null) {
        if (_state.value.importState.busy) return
        if (importBytes == null) {
            // اختيار أسبوع البداية قبل اختيار الملف يُحفظ للمعاينة الجاية.
            if (defaultWeek != null) {
                _state.update {
                    it.copy(
                        importState = it.importState.copy(
                            defaultWeek = defaultWeek
                        )
                    )
                }
            }
            return
        }
        val current = _state.value.importState
        viewModelScope.launch {
            runCatching {
                parseImportPreview(
                    defaultWeek = defaultWeek ?: current.defaultWeek
                        ?: _state.value.currentWeek,
                    sheetName = sheetName ?: current.sheetName
                )
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        importState = it.importState.copy(
                            busy = false,
                            error = "إعادة تحليل الملف فشلت: ${e.message}"
                        )
                    )
                }
            }
        }
    }

    private suspend fun parseImportPreview(defaultWeek: Int, sheetName: String?) {
        val bytes = importBytes ?: return
        val s = _state.value
        val classId = s.selectedClassId ?: return
        _state.update {
            it.copy(
                importState = it.importState.copy(
                    classId = classId,
                    fileName = importFileName,
                    defaultWeek = defaultWeek,
                    sheetName = sheetName,
                    busy = true,
                    error = null,
                    report = null
                )
            )
        }
        val existing = s.students + s.inactiveStudents
        val preview = withContext(Dispatchers.Default) {
            GradeImportParser.parse(
                bytes = bytes,
                fileName = importFileName,
                existingStudents = existing,
                options = ImportOptions(
                    defaultWeek = defaultWeek,
                    sheetName = sheetName
                )
            )
        }
        // الفصل أو الملف قد يتغير أثناء التحليل: لا نعرض معاينة قديمة.
        if (_state.value.selectedClassId != classId || importBytes !== bytes) return
        _state.update {
            it.copy(
                importState = it.importState.copy(
                    preview = preview,
                    sheetName = preview.sheetName ?: sheetName,
                    busy = false
                )
            )
        }
    }

    fun clearImport() {
        importBytes = null
        importFileName = null
        _state.update { it.copy(importState = ImportUiState()) }
    }

    /**
     * حفظ الاستيراد بعد تأكيد المستخدم الصريح في الحوار فقط:
     * - الصفوف الجاهزة فقط؛ الغامض وذو الأخطاء يُتخطى ويُبلَّغ بسببه.
     * - الجديد يُضاف بالترتيب (رقم جلوس تسلسلي بعد آخر طالب)،
     *   والمطابق تامًا/مطبّعًا تُحفظ درجاته على الطالب نفسه بلا تخمين.
     * - خانات الأسبوع تُدمج فوق الحالية (الفارغ في الملف لا يمسح
     *   الموجود)، والمجموع وحده يستبدل الخانات، والغياب يستبدل الدرجة.
     * - أسبوع غير مسموح أو قيمة ليست بخطوة نص تُتخطى وتُبلَّغ.
     */
    fun confirmImportSave() {
        val s = _state.value
        val importState = s.importState
        val preview = importState.preview ?: return
        val classId = s.selectedClassId ?: return
        if (importState.busy || importState.classId != classId ||
            !preview.isUsable
        ) {
            return
        }
        val inactiveIds = s.inactiveStudents.map { it.id }.toSet()
        val allowedWeeks = s.allowedWeeks.toSet()
        _state.update {
            it.copy(importState = it.importState.copy(busy = true, error = null))
        }
        viewModelScope.launch {
            val skipped = mutableListOf<String>()
            val notes = mutableListOf<String>()
            var newStudents = 0
            var matchedStudents = 0
            var gradeWeeksSaved = 0
            runCatching {
                preview.rows.filterNot { it.isReady }.forEach { row ->
                    val reason = when {
                        row.match is NameImportMatch.Ambiguous ->
                            "مطابقة غامضة بين: " + row.match.candidates
                                .joinToString("، ") { it.name }
                        else -> row.issues
                            .filter { it.severity == ImportIssueSeverity.ERROR }
                            .joinToString("؛ ") { it.messageAr }
                            .ifBlank { "غير جاهز للحفظ" }
                    }
                    skipped += "صف ${row.sourceRowNumber} «${row.name}»: $reason"
                }
                // الطلاب الجدد دفعة واحدة بترتيب الملف، ثم درجات الكل.
                val readyRows = preview.readyRows
                val newRows = readyRows.filter {
                    it.match is NameImportMatch.NewStudent
                }
                val newIds = if (newRows.isEmpty()) {
                    emptyList()
                } else {
                    repository.addStudentsBulk(classId, newRows.map { it.name })
                }
                newStudents = newIds.size
                val idByRow = mutableMapOf<Int, Long>()
                newRows.forEachIndexed { index, row ->
                    idByRow[row.sourceRowNumber] = newIds[index]
                    val assignedSeat = repository.getStudent(newIds[index])
                        ?.seatNumber
                    if (row.seatNumber != null && assignedSeat != null &&
                        row.seatNumber != assignedSeat
                    ) {
                        notes += "«${row.name}» رقم جلوسه في الملف " +
                            "${row.seatNumber} وبقى $assignedSeat " +
                            "(تسلسلي بعد آخر طالب في الفصل)"
                    }
                }
                readyRows.forEach { row ->
                    val studentId: Long? = when (val match = row.match) {
                        is NameImportMatch.Exact -> match.studentId.toLongOrNull()
                        is NameImportMatch.Normalized ->
                            match.studentId.toLongOrNull()
                        is NameImportMatch.NewStudent ->
                            idByRow[row.sourceRowNumber]
                        is NameImportMatch.Ambiguous -> null
                    }
                    if (studentId == null) {
                        skipped += "صف ${row.sourceRowNumber} «${row.name}»: " +
                            "تعذر ربطه بطالب"
                        return@forEach
                    }
                    if (studentId.toString() in inactiveIds) {
                        skipped += "صف ${row.sourceRowNumber} «${row.name}»: " +
                            "موجود لكن محذوف من الكشف النشط؛ استرجعه من " +
                            "قائمة الطلاب الأول وبعدين أعد الاستيراد"
                        return@forEach
                    }
                    if (row.match !is NameImportMatch.NewStudent) {
                        matchedStudents++
                    }
                    row.weeks.filter { it.hasAnyValue }.forEach { weekGrades ->
                        val week = weekGrades.week
                        if (week !in allowedWeeks) {
                            skipped += "«${row.name}» أسبوع $week: مش من " +
                                "الأسابيع المسموحة، اتخطى (ضيفه من " +
                                "الإعدادات وأعد الاستيراد لو قصدك)"
                            return@forEach
                        }
                        runCatching {
                            saveImportedWeek(studentId, weekGrades, row.name, notes)
                        }.onSuccess { saved ->
                            if (saved) gradeWeeksSaved++
                        }.onFailure { e ->
                            skipped += "«${row.name}» أسبوع $week: " +
                                (e.message ?: "فشل الحفظ")
                        }
                    }
                }
            }.onFailure { e ->
                notes += "توقف الحفظ عند خطأ: ${e.message}؛ " +
                    "اللي اتحفظ قبلها مذكور في التقرير"
            }
            val report = ImportSaveReport(
                newStudents = newStudents,
                matchedStudents = matchedStudents,
                gradeWeeksSaved = gradeWeeksSaved,
                skipped = skipped,
                notes = notes
            )
            _state.update {
                it.copy(
                    importState = it.importState.copy(
                        busy = false,
                        report = report
                    )
                )
            }
            showMessage(
                "خلص الاستيراد: $newStudents طالب جديد، " +
                    "$gradeWeeksSaved أسبوع درجات، " +
                    "${skipped.size} متخطي. راجع التقرير في الشاشة."
            )
        }
    }

    /** حفظ أسبوع مستورد واحد؛ true إن حُفظ فعلًا. القيم الفاسدة تُرفض بلا قصّ. */
    private suspend fun saveImportedWeek(
        studentId: Long,
        weekGrades: ImportWeekGrades,
        studentName: String,
        notes: MutableList<String>
    ): Boolean {
        if (weekGrades.absent) {
            repository.recordAbsence(studentId, weekGrades.week)
            return true
        }
        val components = ComponentScores(
            assessment = weekGrades.assessment?.also {
                requireValidComponent(it, GradeComponent.ASSESSMENT)
            },
            homework = weekGrades.homework?.also {
                requireValidComponent(it, GradeComponent.HOMEWORK)
            },
            attendance = weekGrades.attendance?.also {
                requireValidComponent(it, GradeComponent.ATTENDANCE)
            }
        )
        if (!components.isEmpty) {
            repository.recordComponents(studentId, weekGrades.week, components)
            val declaredTotal = weekGrades.total
            if (declaredTotal != null &&
                (weekGrades.componentSum == null || weekGrades.totalMismatch)
            ) {
                notes += "«$studentName» أسبوع ${weekGrades.week}: المجموع " +
                    "المكتوب ${formatGrade(declaredTotal)} لم يُحفظ؛ " +
                    "الخانات هي المعتمدة ومجموعها " +
                    "${formatGrade(components.total)}"
            }
            return true
        }
        val total = weekGrades.total ?: return false
        when (val validation = validateGrade(total)) {
            is GradeValidation.Valid -> Unit
            is GradeValidation.Invalid -> throw IllegalArgumentException(
                "مجموع ${formatGrade(total)} غير صالح (${validation.reason})؛ " +
                    "لازم من صفر لحد 40 وبخطوة نص"
            )
        }
        repository.recordGrade(studentId, weekGrades.week, total)
        return true
    }

    private fun requireValidComponent(value: Double, component: GradeComponent) {
        when (val validation = validateComponent(value, component)) {
            is GradeValidation.Valid -> Unit
            is GradeValidation.Invalid -> throw IllegalArgumentException(
                "خانة ${component.arabicName} قيمتها ${formatGrade(value)} " +
                    "غير صالحة (${validation.reason})؛ حدها " +
                    "${formatGrade(component.maxScore)} وبخطوة نص"
            )
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        appContext.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getString(0)?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        }
    }.getOrNull()

    // ---------- أسماء من صورة سجل (OCR مطبوع، مراجعة ثم تأكيد) ----------

    /**
     * صورة من منتقي النظام: تُنسخ إلى cacheDir/ocr ثم يقرأها
     * TesseractOcrEngine في خيط خلفي. النتيجة اقتراحات مراجعة فقط؛
     * لا حفظ تلقائي أبدًا، والفشل يفتح إدخالًا يدويًا/لصقًا في نفس
     * الجلسة. الصورة المقصوصة على عمود الأسماء هي المسار المعتمد.
     */
    fun onPhotoPicked(uri: Uri) {
        val classId = _state.value.selectedClassId ?: return
        val previousPath = _state.value.photoState.imagePath
        _state.update {
            it.copy(
                photoState = PhotoNamesUiState(classId = classId, busy = true)
            )
        }
        viewModelScope.launch {
            runCatching {
                val imageFile = withContext(Dispatchers.IO) {
                    copyPhotoToCache(uri)
                }
                if (previousPath != null && previousPath != imageFile.absolutePath) {
                    deletePhotoCache(previousPath)
                }
                val outcome = withContext(Dispatchers.Default) {
                    val engine = ocrEngine
                        ?: TesseractOcrEngine(appContext).also { ocrEngine = it }
                    engine.recognize(imageFile.absolutePath)
                }
                if (_state.value.selectedClassId != classId) {
                    // الفصل اتغير أثناء القراءة: لا جلسة لفصل غلط.
                    deletePhotoCache(imageFile.absolutePath)
                    return@runCatching
                }
                val imageRef = OcrImageRef(imageFile.absolutePath)
                val (session, error) = when (outcome) {
                    is OcrOutcome.Success -> {
                        val parsed = NameReviewSession.fromOcr(
                            imageRef, outcome.result
                        )
                        parsed to if (parsed.entries.isEmpty()) {
                            "المحرك مقراش أسماء واضحة من الصورة دي. قصّ " +
                                "عمود الأسماء بس وصوّر بإضاءة أحسن، أو " +
                                "اكتب/الصق الأسماء يدويًا تحت."
                        } else {
                            null
                        }
                    }
                    is OcrOutcome.Failure -> NameReviewSession.manual(imageRef) to
                        ("قراءة الصورة فشلت: ${outcome.message} " +
                            "اكتب الأسماء يدويًا أو الصقها تحت، " +
                            "بنفس المراجعة والحفظ.")
                    OcrOutcome.NeedsManualEntry ->
                        NameReviewSession.manual(imageRef) to
                            "اكتب الأسماء يدويًا أو الصقها تحت."
                }
                _state.update {
                    it.copy(
                        photoState = PhotoNamesUiState(
                            classId = classId,
                            imagePath = imageFile.absolutePath,
                            session = session,
                            error = error
                        )
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        photoState = PhotoNamesUiState(
                            classId = classId,
                            session = NameReviewSession.manual(null),
                            error = "نسخ/قراءة الصورة فشل: ${e.message} " +
                                "اكتب الأسماء يدويًا أو الصقها تحت."
                        )
                    )
                }
            }
        }
    }

    private fun copyPhotoToCache(uri: Uri): File {
        val dir = File(appContext.cacheDir, "ocr").apply { mkdirs() }
        val extension = appContext.contentResolver.getType(uri)
            ?.substringAfter('/', "")
            ?.filter { it.isLetterOrDigit() }
            ?.takeIf { it.isNotEmpty() && it.length <= 5 }
            ?: "img"
        val target = File(
            dir, "names-${System.currentTimeMillis()}.$extension"
        )
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("تعذر فتح الصورة المختارة")
        input.use { stream ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= MAX_PHOTO_BYTES) {
                        "الصورة كبيرة أكثر من اللازم (الحد ٣٠ ميجا)"
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        require(target.length() > 0L) { "الصورة المختارة فارغة" }
        return target
    }

    /** جلسة يدوية فارغة بلا صورة (سجل خط يد أو بلا صورة أصلًا). */
    fun startManualPhotoNames() {
        val classId = _state.value.selectedClassId ?: return
        val current = _state.value.photoState
        if (current.session != null && current.classId == classId) return
        _state.update {
            it.copy(
                photoState = PhotoNamesUiState(
                    classId = classId,
                    session = NameReviewSession.manual(null)
                )
            )
        }
    }

    /** لصق أسماء متعددة الأسطر في جلسة المراجعة (يستبدل القائمة الحالية). */
    fun applyPastedPhotoNames(text: String) {
        val classId = _state.value.selectedClassId ?: return
        if (text.isBlank()) return
        val current = _state.value.photoState
        val imageRef = current.imagePath?.let { OcrImageRef(it) }
        _state.update {
            it.copy(
                photoState = current.copy(
                    classId = classId,
                    session = NameReviewSession.fromText(imageRef, text),
                    error = null,
                    report = null
                )
            )
        }
    }

    fun editPhotoName(entryId: Long, text: String) =
        updatePhotoSession { it.edit(entryId, text) }

    fun removePhotoName(entryId: Long) =
        updatePhotoSession { it.remove(entryId) }

    fun addPhotoName(afterEntryId: Long? = null) =
        updatePhotoSession { it.add("", afterEntryId) }

    fun movePhotoName(entryId: Long, delta: Int) =
        updatePhotoSession { session ->
            val index = session.entries.indexOfFirst { it.id == entryId }
            if (index < 0) session else session.move(entryId, index + delta)
        }

    private fun updatePhotoSession(
        transform: (NameReviewSession) -> NameReviewSession
    ) {
        _state.update { state ->
            val session = state.photoState.session ?: return@update state
            state.copy(
                photoState = state.photoState.copy(
                    session = transform(session),
                    report = null
                )
            )
        }
    }

    /**
     * حفظ الأسماء بعد تأكيد صريح في الحوار فقط: تُلحق بعد آخر طالب
     * موجود بأرقام جلوس تسلسلية بترتيب المراجعة، ثم تُحذف صورة الكاش.
     */
    fun confirmPhotoNamesSave() {
        val s = _state.value
        val photoState = s.photoState
        val session = photoState.session ?: return
        val classId = s.selectedClassId ?: return
        if (photoState.busy || photoState.classId != classId ||
            !session.canConfirm
        ) {
            return
        }
        val names = session.namesForSaveAfterUserConfirmation()
        val imagePath = photoState.imagePath
        _state.update {
            it.copy(photoState = it.photoState.copy(busy = true, error = null))
        }
        viewModelScope.launch {
            runCatching { repository.addStudentsBulk(classId, names) }
                .onSuccess { ids ->
                    deletePhotoCache(imagePath)
                    _state.update {
                        it.copy(
                            photoState = PhotoNamesUiState(
                                report = "اتحفظ ${ids.size} اسم بالترتيب " +
                                    "بعد آخر طالب في الفصل، واتمسحت " +
                                    "صورة الكاش المؤقتة."
                            )
                        )
                    }
                    showMessage("اتحفظ ${ids.size} اسم من مراجعة الصورة.")
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(
                            photoState = it.photoState.copy(
                                busy = false,
                                error = "حفظ الأسماء فشل: ${e.message} " +
                                    "القائمة لسه موجودة للمراجعة."
                            )
                        )
                    }
                }
        }
    }

    /** إلغاء جلسة الصورة: حذف صورة الكاش ورمي القائمة بلا أي حفظ. */
    fun cancelPhotoNames() {
        deletePhotoCache(_state.value.photoState.imagePath)
        _state.update { it.copy(photoState = PhotoNamesUiState()) }
    }

    private fun deletePhotoCache(path: String?) {
        if (path.isNullOrBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { File(path).delete() }
        }
    }

    fun updateStudent(studentId: String, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            // لا renameStudent في المستودع بعد: تحديث مباشر عبر DAO (فجوة موثقة).
            runCatching {
                val id = studentId.toLong()
                val entity = database.studentDao().getById(id)
                    ?: throw IllegalStateException("الطالب غير موجود")
                database.studentDao().update(
                    entity.copy(
                        name = clean,
                        normalizedName = ArabicText.normalize(clean)
                    )
                )
            }
                .onSuccess { showMessage("اتعدل الاسم إلى: $clean") }
                .onFailure { showMessage("التعديل فشل: ${it.message}") }
        }
    }

    /**
     * حذف طالب من الكشف النشط = تعطيله بدرجاته محفوظة (تصميم طبقة البيانات)،
     * وقابل للاسترجاع من قسم «محذوفون من الكشف» في قائمة الطلاب.
     * التأكيد في الواجهة قبل النداء.
     */
    fun deleteStudent(student: Student) {
        viewModelScope.launch {
            runCatching {
                repository.setStudentActive(student.id.toLong(), false)
            }.onSuccess {
                showMessage("«${student.name}» اتشال من الكشف النشط ودرجاته محفوظة للاسترجاع.")
            }.onFailure { showMessage("الحذف فشل: ${it.message}") }
        }
    }

    fun restoreStudent(student: Student) {
        viewModelScope.launch {
            runCatching {
                repository.setStudentActive(student.id.toLong(), true)
            }.onSuccess {
                showMessage("رجع للكشف: ${student.name}")
            }.onFailure { showMessage("الاسترجاع فشل: ${it.message}") }
        }
    }

    /**
     * تعديل متوسط طالب يدويًا أو إلغاؤه (null = رجوع للمحسوب).
     * الحفظ والتسجيل في EditLog عبر Repository.setAverageOverride؛
     * الواجهة تحدّث فورًا وترجع عند الفشل، والتدفق الحي يؤكد القيمة.
     */
    fun setStudentAverageOverride(student: Student, value: Double?) {
        val previous = _state.value.averageOverrides
        _state.update { s ->
            s.copy(
                averageOverrides = if (value == null) {
                    s.averageOverrides - student.id
                } else {
                    s.averageOverrides + (student.id to value)
                }
            )
        }
        viewModelScope.launch {
            runCatching {
                repository.setAverageOverride(student.id.toLong(), value)
            }.onSuccess {
                showMessage(
                    if (value == null) {
                        "اتلغى التعديل اليدوي لمتوسط ${student.name}؛ " +
                            "رجع للمحسوب من الدرجات."
                    } else {
                        "متوسط ${student.name} بقى معدّل يدويًا: " +
                            formatAverageDisplay(
                                value, _state.value.averageRounding, value
                            ) + " واتسجل في سجل التعديلات."
                    }
                )
            }.onFailure {
                _state.update { it.copy(averageOverrides = previous) }
                showMessage("تعديل المتوسط فشل: ${it.message}")
            }
        }
    }

    fun restoreTrashItem(item: TrashItem) {
        viewModelScope.launch {
            runCatching { repository.restoreGradeById(item.id) }
                .onSuccess { showMessage("اتسترجع: ${item.description}") }
                .onFailure { showMessage("الاسترجاع فشل: ${it.message}") }
        }
    }

    // ---------- الإعدادات ----------

    /**
     * حفظ الإعدادات ومعها المقسوم عليه اليدوي (null = تلقائي بعدد
     * الأسابيع) وطريقة تقريب عرض/نطق المتوسط، كلٌّ في مكانه بالمستودع.
     */
    fun saveSettings(
        settings: AppSettings,
        divisorOverride: Int? = _state.value.divisorOverride,
        averageRounding: AverageRounding = _state.value.averageRounding
    ) {
        require(divisorOverride == null || divisorOverride > 0) {
            "المقسوم عليه اليدوي يجب أن يكون أكبر من صفر"
        }
        val clean = settings.copy(
            maxScore = settings.maxScore.coerceIn(1.0, 1000.0),
            currentWeek = settings.currentWeek
                .takeIf { it in _state.value.allowedWeeks } ?: _state.value.currentWeek,
            dictationSpeed = settings.dictationSpeed.coerceIn(0.5f, 1.5f),
            ttsRate = settings.ttsRate.coerceIn(0.5f, 2.0f)
        )
        _state.update { s ->
            s.copy(
                settings = clean,
                divisorOverride = divisorOverride,
                averageRounding = averageRounding,
                classes = s.classes.map {
                    if (it.id == s.selectedClassId) {
                        it.copy(maxScore = clean.maxScore, currentWeek = clean.currentWeek)
                    } else {
                        it
                    }
                }
            )
        }
        viewModelScope.launch {
            runCatching {
                repository.updateSettings {
                    it.copy(
                        dictationSpeed = clean.dictationSpeed,
                        ttsEnabled = clean.ttsEnabled
                    )
                }
                repository.setDivisorOverride(divisorOverride)
                repository.setAverageRounding(averageRounding)
                // النهاية العظمى والأسبوع الحالي لكل فصل في ClassEntity.
                classEntities.firstOrNull { it.id == _state.value.selectedClassId }
                    ?.let { entity ->
                        repository.updateClass(
                            entity.copy(
                                maxScore = clean.maxScore,
                                currentWeek = clean.currentWeek
                            )
                        )
                    }
            }.onSuccess { showMessage("اتحفظت الإعدادات.") }
                .onFailure { showMessage("حفظ الإعدادات فشل: ${it.message}") }
        }
    }

    // ---------- نطق TTS مع watchdog ----------

    private fun speakIfEnabled(text: String) {
        val s = _state.value
        if (!s.settings.ttsEnabled) return
        speakWithWatchdog(text, s.settings.ttsRate) { }
    }

    /**
     * نطق مع مهلة احتياطية: إن لم يصل onDone من TTS في وقت معقول
     * (تقدير حسب طول النص) نكمل كأنه انتهى حتى لا تعلق الإملاء.
     */
    private fun speakWithWatchdog(text: String, rate: Float, onDone: () -> Unit) {
        speakWatchdogJob?.cancel()
        var finished = false
        fun finish() {
            viewModelScope.launch {
                if (finished) return@launch
                finished = true
                speakWatchdogJob?.cancel()
                _state.update { it.copy(isSpeaking = false) }
                onDone()
            }
        }
        _state.update { it.copy(isSpeaking = true) }
        val started = tts.speak(text, rate) { finish() }
        if (!started) {
            // لا صوت عربي: بديل بصري، ومهلة قصيرة لقراءة البطاقة قبل الاستماع.
            speakWatchdogJob = viewModelScope.launch {
                delay(900)
                finish()
            }
            return
        }
        val estimateMs = (4_000L + text.length * 220L / rate.coerceAtLeast(0.5f))
            .toLong().coerceIn(4_000L, 30_000L)
        speakWatchdogJob = viewModelScope.launch {
            delay(estimateMs)
            tts.stop()
            finish()
        }
    }

    // ---------- إملاء المتوسطات ----------

    fun startDictation() {
        val s = _state.value
        if (s.students.isEmpty()) {
            _state.update {
                it.copy(dictationMessage = "ضيف طلاب الفصل الأول من قائمة الطلاب.")
            }
            return
        }
        if (s.dictation.isActive) return
        applyDictationEvent(DictationEvent.Start(s.students.size))
    }

    fun dictationEvent(event: DictationEvent) = applyDictationEvent(event)

    fun stopDictation() {
        val s = _state.value
        cancelRecording()
        speakWatchdogJob?.cancel()
        tts.stop()
        if (s.dictation.isActive) {
            applyDictationEvent(DictationEvent.Finish)
        }
        _state.update { it.copy(isSpeaking = false) }
    }

    /** أمر صوتي/نصي أثناء الإملاء: أوامر الإملاء بس، والرصد/المسح مرفوض. */
    fun dictationVoiceCommand(text: String) {
        val event = DictationMachine.parseCommand(text)
        if (event == null) {
            _state.update {
                it.copy(
                    dictationMessage = "مفهمتش «$text». الأوامر: اللي بعده، كرر، ارجع، " +
                        "قف، كمل، إنهاء."
                )
            }
            return
        }
        applyDictationEvent(event)
    }

    private fun applyDictationEvent(event: DictationEvent) {
        val transition = DictationMachine.transition(_state.value.dictation, event)
        if (!transition.accepted) {
            _state.update {
                it.copy(dictationMessage = transition.reason ?: "الأمر مش متاح دلوقتي.")
            }
            return
        }
        // أي انتقال يوقف التسجيل الحالي؛ الميك لا يفتح إلا في LISTENING بعد النطق.
        if (transition.state.kind != DictationStateKind.LISTENING) {
            cancelRecording()
        }
        _state.update {
            it.copy(dictation = transition.state, dictationMessage = null)
        }
        when (transition.effect) {
            DictationEffect.SPEAK_CURRENT -> speakCurrentDictation()
            DictationEffect.STOP_SPEAKING -> {
                speakWatchdogJob?.cancel()
                tts.stop()
                _state.update {
                    it.copy(
                        isSpeaking = false,
                        dictationMessage = "متوقف. اضغط «كمل» أو قولها للمتابعة من نفس الطالب."
                    )
                }
            }
            DictationEffect.FINISHED -> {
                speakWatchdogJob?.cancel()
                tts.stop()
                _state.update {
                    it.copy(
                        isSpeaking = false,
                        dictationMessage = "خلصنا إملاء متوسطات الفصل."
                    )
                }
                speakIfEnabled("خلصنا إملاء المتوسطات")
            }
            DictationEffect.NONE -> {
                if (transition.state.kind == DictationStateKind.LISTENING) {
                    autoListenForDictationCommand()
                }
            }
        }
    }

    private fun speakCurrentDictation() {
        val s = _state.value
        val student = s.students.getOrNull(s.dictation.index) ?: return
        cancelRecording() // الميك مغلق أثناء النطق
        // النطق بالمتوسط الفعلي: اليدوي إن وُجد، وبطريقة التقريب المختارة.
        val effective = s.effectiveAverageOf(student.id)
        val spoken = "رقم ${ArabicNumbers.speakInt(s.dictation.index + 1)}، " +
            "${student.name}، المتوسط " +
            ArabicNumbers.speakAverage(
                spokenAverageValue(effective, s.averageRounding)
            )
        if (!s.settings.ttsEnabled) {
            // بديل بصري: البطاقة معروضة، وننتقل للاستماع بعد مهلة قصيرة.
            _state.update { it.copy(isSpeaking = false) }
            speakWatchdogJob?.cancel()
            speakWatchdogJob = viewModelScope.launch {
                delay(900)
                if (_state.value.dictation.kind == DictationStateKind.SPEAKING) {
                    applyDictationEvent(DictationEvent.SpeechFinished)
                }
            }
            return
        }
        speakWithWatchdog(spoken, s.settings.dictationSpeed) {
            if (_state.value.dictation.kind == DictationStateKind.SPEAKING) {
                applyDictationEvent(DictationEvent.SpeechFinished)
            }
        }
    }

    /** بعد انتهاء النطق: نافذة استماع ٦ ثوانٍ لأمر إملاء (إن توفر مايك ومحرك). */
    private fun autoListenForDictationCommand() {
        val s = _state.value
        if (s.micPermissionGranted != true || s.keyboardMode) {
            _state.update {
                it.copy(
                    dictationMessage = "استخدم الأزرار تحت (اللي بعده/كرر/ارجع/قف/إنهاء) " +
                        "أو اكتب الأمر."
                )
            }
            return
        }
        startRecording(purposeIsDictation = true)
        if (_state.value.isRecording) {
            dictationListenJob?.cancel()
            dictationListenJob = viewModelScope.launch {
                delay(6_000)
                if (_state.value.isRecording &&
                    _state.value.dictation.kind == DictationStateKind.LISTENING
                ) {
                    stopRecordingAndTranscribe()
                }
            }
        }
    }

    // ---------- تصدير ونسخ احتياطي ----------

    enum class ExportFormat(val mimeType: String, val label: String, val extension: String) {
        CSV("text/csv", "CSV", "csv"),
        XLSX(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "XLSX", "xlsx"
        ),
        PDF("application/pdf", "PDF", "pdf")
    }

    private fun classExportData(): ClassExportData {
        val s = _state.value
        val clazz = s.selectedClass ?: throw IllegalStateException("اختار فصل الأول")
        return ClassExportData(
            classId = clazz.id.toString(),
            className = clazz.name,
            maxScore = s.maxScore,
            students = s.students.map { student ->
                StudentExportData(
                    id = student.id,
                    name = student.name,
                    seatNumber = student.seatNumber,
                    grades = s.allowedGradesOf(student.id),
                    weekGrades = s.allowedWeekGradesOf(student.id)
                )
            },
            updatedAtMillis = System.currentTimeMillis(),
            allowedWeeks = s.allowedWeeks,
            // المقسوم اليدوي كما هو (null = تلقائي) والمتوسطات اليدوية
            // وطريقة التقريب تمر للتصدير كما تظهر في الواجهة والإملاء.
            divisor = s.divisorOverride,
            averageOverrides = s.averageOverrides.filterKeys { id ->
                s.students.any { it.id == id }
            },
            rounding = s.averageRounding
        )
    }

    private fun exportBytes(format: ExportFormat): ByteArray {
        val data = classExportData()
        return when (format) {
            ExportFormat.CSV -> CsvExporter.exportClassCsv(data)
            ExportFormat.XLSX -> XlsxExporter.exportClassXlsx(data)
            ExportFormat.PDF -> PdfExporter.exportClassPdf(data)
        }
    }

    private fun exportFileName(format: ExportFormat): String {
        val className = _state.value.selectedClass?.name ?: "فصل"
        return "كشف-$className.${format.extension}"
    }

    /** تصدير ثم مشاركة عبر ShareHelper (FileProvider). */
    fun shareExport(format: ExportFormat) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.Default) { exportBytes(format) }
                ShareHelper.shareFile(
                    appContext, bytes, exportFileName(format), format.mimeType,
                    chooserTitle = "مشاركة تقرير ${format.label}"
                )
            }.onSuccess {
                showMessage("جاهز للمشاركة: تقرير ${format.label}")
            }.onFailure {
                showMessage("التصدير فشل: ${it.message}")
            }
            _state.update { it.copy(busy = false) }
        }
    }

    /** تصدير ثم حفظ في وجهة اختارها المستخدم عبر SAF. */
    fun saveExportTo(format: ExportFormat, destination: Uri) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.Default) { exportBytes(format) }
                withContext(Dispatchers.IO) {
                    ShareHelper.writeToUri(appContext, destination, bytes)
                }
            }.onSuccess {
                showMessage("اتحفظ تقرير ${format.label} في المكان اللي اخترته.")
            }.onFailure {
                showMessage("الحفظ فشل: ${it.message}")
            }
            _state.update { it.copy(busy = false) }
        }
    }

    /** لقطة نسخة احتياطية من كل الفصول عبر DAOs (لا دالة جاهزة في المستودع). */
    private suspend fun currentBackupData(): BackupData {
        val classes = repository.getClasses()
        val overridesByStudent = repository.averageOverridesByStudent()
        val backupClasses = classes.map { clazz ->
            val students = repository.getStudents(clazz.id)
            BackupClass(
                id = clazz.id.toString(),
                name = clazz.name,
                maxScore = clazz.maxScore,
                students = students.map { student ->
                    // النسخة الاحتياطية تحفظ كل الدرجات حتى أسابيع غير مسموحة حاليًا.
                    val grades = database.gradeDao().getAllForStudent(student.id)
                        .filter { it.week in 1..52 }
                        .map { grade ->
                            val weekGrade = grade.toWeekGrade()
                            BackupGrade(
                                week = grade.week,
                                state = weekGrade.toGradeState(),
                                updatedAtMillis = grade.updatedAt,
                                components = weekGrade.components
                                    .takeIf { !it.isEmpty },
                                legacyTotalOnly = weekGrade.isLegacyTotalOnly
                            )
                        }
                    BackupStudent(
                        id = student.id.toString(),
                        name = student.name,
                        seatNumber = student.seatNumber,
                        aliases = splitAliases(student.aliasesJoined),
                        grades = grades,
                        averageOverride = overridesByStudent[student.id]?.value,
                        averageOverrideUpdatedAtMillis =
                            overridesByStudent[student.id]?.updatedAt ?: 0L
                    )
                }
            )
        }
        val settings = repository.getSettings()
        return BackupData(
            schemaVersion = BackupManager.CURRENT_SCHEMA_VERSION,
            exportedAtMillis = System.currentTimeMillis(),
            classes = backupClasses,
            settings = mapOf(
                "dictationSpeed" to settings.dictationSpeed.toString(),
                "ttsEnabled" to settings.ttsEnabled.toString(),
                "allowedWeeks" to _state.value.allowedWeeks.joinToString(","),
                // فارغ = مقسوم تلقائي بعدد الأسابيع.
                "divisorOverride" to (settings.divisorOverride?.toString() ?: ""),
                "averageRounding" to settings.averageRounding
            ),
            settingsUpdatedAtMillis = System.currentTimeMillis()
        )
    }

    fun backupTo(destination: Uri) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching {
                val bytes = BackupManager.exportBackup(currentBackupData())
                withContext(Dispatchers.IO) {
                    ShareHelper.writeToUri(appContext, destination, bytes)
                }
            }.onSuccess { showMessage("اتعملت نسخة احتياطية. احفظها في مكان آمن.") }
                .onFailure { showMessage("النسخ الاحتياطي فشل: ${it.message}") }
            _state.update { it.copy(busy = false) }
        }
    }

    /**
     * استعادة باستبدال كامل بعد تأكيد الواجهة: تحقق BackupManager أولًا،
     * ثم حفظ ذري عبر DAOs (فجوة موثقة: لا applyBackup في المستودع).
     * سجل التعديلات القديم لا يُستعاد.
     */
    fun restoreFrom(source: Uri) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(source)
                        ?.use { it.readBytes() }
                        ?: throw IllegalStateException("تعذر قراءة ملف النسخة")
                }
                val incoming = BackupManager.importBackup(
                    bytes, currentBackupData(), BackupImportMode.REPLACE
                )
                applyBackupData(incoming)
            }.onSuccess {
                showMessage("اتستعادت النسخة الاحتياطية. راجع الطلاب والدرجات.")
            }.onFailure {
                showMessage("الاستعادة فشلت، البيانات الحالية زي ما هي: ${it.message}")
            }
            _state.update { it.copy(busy = false) }
        }
    }

    private suspend fun applyBackupData(data: BackupData) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            // حذف الفصول الحالية يمسح طلابها ودرجاتها بالتتابع (CASCADE).
            database.classDao().getAll().forEach { database.classDao().delete(it) }
            var firstClassId: Long? = null
            data.classes.forEach { backupClass ->
                val classId = database.classDao().insert(
                    ClassEntity(
                        name = backupClass.name,
                        maxScore = backupClass.maxScore,
                        currentWeek = null,
                        createdAt = now
                    )
                )
                if (firstClassId == null) firstClassId = classId
                backupClass.students.forEachIndexed { index, backupStudent ->
                    val studentId = database.studentDao().insert(
                        StudentEntity(
                            classId = classId,
                            name = backupStudent.name,
                            normalizedName = ArabicText.normalize(backupStudent.name),
                            aliasesJoined = com.rasd.assistant.data.joinAliases(
                                backupStudent.aliases
                            ),
                            seatNumber = backupStudent.seatNumber ?: (index + 1),
                            active = true
                        )
                    )
                    backupStudent.grades.forEach { backupGrade ->
                        // الخانات والمجموع القديم يُستعادان كما في النسخة،
                        // بلا توزيع مجموع على خانات تخمينًا.
                        val components = backupGrade.components
                        val gradeEntity = if (
                            backupGrade.state == GradeState.Unrecorded
                        ) {
                            null
                        } else {
                            GradeEntity(
                                studentId = studentId, week = backupGrade.week,
                                value = when (val state = backupGrade.state) {
                                    is GradeState.Recorded -> state.value
                                    else -> components?.total
                                },
                                isAbsent = backupGrade.state == GradeState.Absent,
                                updatedAt = backupGrade.updatedAtMillis
                                    .takeIf { it > 0 } ?: now,
                                deletedAt = if (
                                    backupGrade.state == GradeState.Deleted
                                ) {
                                    backupGrade.updatedAtMillis
                                        .takeIf { it > 0 } ?: now
                                } else {
                                    null
                                },
                                assessmentScore = components?.assessment,
                                homeworkScore = components?.homework,
                                attendanceScore = components?.attendance,
                                legacyTotalOnly = backupGrade.legacyTotalOnly &&
                                    components == null
                            )
                        }
                        if (gradeEntity != null) {
                            database.gradeDao().upsert(gradeEntity)
                        }
                    }
                    backupStudent.averageOverride
                        ?.takeIf { it.isFinite() && it >= 0.0 }
                        ?.let { overrideValue ->
                            database.averageOverrideDao().upsert(
                                AverageOverrideEntity(
                                    studentId = studentId,
                                    value = overrideValue,
                                    updatedAt = backupStudent
                                        .averageOverrideUpdatedAtMillis
                                        .takeIf { it > 0 } ?: now
                                )
                            )
                        }
                }
            }
            val restoredWeeks = data.settings["allowedWeeks"]
                ?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
                ?.filter { it in 1..52 }?.distinct()?.sorted()
                ?.takeIf { it.isNotEmpty() }
            val speed = data.settings["dictationSpeed"]?.toFloatOrNull()
            val ttsOn = data.settings["ttsEnabled"]?.toBooleanStrictOrNull()
            // مفتاح موجود وفارغ = مقسوم تلقائي؛ غائب = إبقاء الحالي.
            val restoredDivisor = data.settings["divisorOverride"]?.let { raw ->
                raw.trim().toIntOrNull()?.takeIf { it > 0 }
            }
            val divisorKeyPresent = data.settings.containsKey("divisorOverride")
            val restoredRounding = data.settings["averageRounding"]
                ?.let { AverageRounding.fromName(it).name }
            val current = repository.getSettings()
            database.settingsDao().upsert(
                current.copy(
                    activeClassId = firstClassId,
                    dictationSpeed = speed?.coerceIn(0.5f, 2.0f)
                        ?: current.dictationSpeed,
                    ttsEnabled = ttsOn ?: current.ttsEnabled,
                    allowedWeeksCsv = restoredWeeks?.joinToString(",")
                        ?: current.allowedWeeksCsv,
                    divisorOverride = if (divisorKeyPresent) {
                        restoredDivisor
                    } else {
                        current.divisorOverride
                    },
                    averageRounding = restoredRounding ?: current.averageRounding
                )
            )
            if (restoredWeeks != null) {
                _state.update { it.copy(allowedWeeks = restoredWeeks) }
            }
        }
        _state.update { it.copy(selectedClassId = null, students = emptyList()) }
    }

    /** وصف عربي لسطر سجل تعديلات. */
    private fun EditLogEntity.toUiEntry(s: UiState): EditLogEntry {
        fun valueText(
            value: Double?, absent: Boolean?, deletedAt: Long?,
            assessment: Double?, homework: Double?, attendance: Double?,
            legacyTotalOnly: Boolean?
        ): String {
            if (value == null && absent == null && deletedAt == null &&
                assessment == null && homework == null && attendance == null
            ) {
                return "غير مرصود"
            }
            val components = ComponentScores(assessment, homework, attendance)
            val weekGrade = when {
                absent == true -> WeekGrade.ABSENT
                !components.isEmpty -> WeekGrade(components = components)
                value != null -> WeekGrade(legacyTotal = value)
                else -> WeekGrade.UNRECORDED
            }
            // legacyTotalOnly بلا قيمة/خانات لا يضيف معنى؛ العرض من القيم نفسها.
            return weekGradeText(
                if (deletedAt != null) {
                    weekGrade.copy(isDeleted = true)
                } else {
                    weekGrade
                }
            )
        }
        val opText = when (opType) {
            EditOp.CREATE -> "تسجيل"
            EditOp.UPDATE -> "تعديل"
            EditOp.DELETE -> "مسح"
            EditOp.RESTORE -> "استرجاع"
            EditOp.UNDO -> "تراجع"
            EditOp.AVERAGE_OVERRIDE -> "تعديل متوسط يدوي"
            else -> opType
        }
        val studentName = s.students
            .firstOrNull { it.id == studentId?.toString() }?.name ?: ""
        // سطر الـoverride بلا أسبوع: القيم هي المتوسط اليدوي قبل/بعد،
        // وnull يعني «المحسوب من الدرجات».
        val description = if (opType == EditOp.AVERAGE_OVERRIDE) {
            fun overrideText(value: Double?): String =
                value?.let { formatGrade(it) } ?: "المحسوب"
            "$opText: من «${overrideText(oldValue)}» إلى «${overrideText(newValue)}»"
        } else {
            "$opText: من «${valueText(
                oldValue, oldIsAbsent, oldDeletedAt,
                oldAssessmentScore, oldHomeworkScore, oldAttendanceScore,
                oldLegacyTotalOnly
            )}» إلى «${valueText(
                newValue, newIsAbsent, newDeletedAt,
                newAssessmentScore, newHomeworkScore, newAttendanceScore,
                newLegacyTotalOnly
            )}»"
        } + if (undoneAt != null) " (اتتراجع عنها)" else ""
        return EditLogEntry(
            id = id,
            timestampMillis = timestamp,
            description = description,
            studentName = studentName,
            week = week
        )
    }

    private companion object {
        /** حد حجم ملف الاستيراد قبل التحليل (حماية ذاكرة). */
        const val MAX_IMPORT_BYTES: Int = 20 * 1024 * 1024

        /** حد حجم صورة السجل المنسوخة للكاش. */
        const val MAX_PHOTO_BYTES: Long = 30L * 1024 * 1024
    }
}
