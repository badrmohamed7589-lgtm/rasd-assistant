package com.rasd.assistant.ui

import android.app.Application
import android.net.Uri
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
import com.rasd.assistant.data.toGradeState
import com.rasd.assistant.domain.AllowedWeeks
import com.rasd.assistant.domain.ArabicNumbers
import com.rasd.assistant.domain.ArabicText
import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.CommandParser
import com.rasd.assistant.domain.DictationEffect
import com.rasd.assistant.domain.DictationEvent
import com.rasd.assistant.domain.DictationMachine
import com.rasd.assistant.domain.DictationStateKind
import com.rasd.assistant.domain.EditValue
import com.rasd.assistant.domain.GradeInvalidReason
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.ParseResult
import com.rasd.assistant.domain.ParserContext
import com.rasd.assistant.domain.Student
import com.rasd.assistant.domain.Target
import com.rasd.assistant.domain.WeeksConfig
import com.rasd.assistant.domain.formatGrade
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
import com.rasd.assistant.voice.AudioRecorder
import com.rasd.assistant.voice.SpeechEngine
import com.rasd.assistant.voice.SpeechResult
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

/**
 * ViewModel واحد بحالة واحدة [UiState].
 *
 * العقود الفعلية المستخدمة (طُوبقت مع data/export بعد ظهورهما بالتوازي):
 * - RasdApplication.repository / RasdRepository(RasdDatabase.getInstance(context))
 * - ensureSeeded, purgeExpiredTrash, observeClasses/Settings/Trash,
 *   observeStudents, observeGrades, observeEditLog, setActiveClass,
 *   updateClass, updateSettings, addStudent, addStudentsBulk, importCsv,
 *   setStudentActive, recordGrade, recordAbsence, deleteGrade,
 *   restoreGradeById, undoLast, undoStack.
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

    private val tts = TtsSpeaker(appContext)
    private val recorder = AudioRecorder(appContext)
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
                            gradeStateText(row.grade.toGradeState()),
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
                        repository.observeGrades(classId).collect { entities ->
                            val grades = entities.groupBy { it.studentId.toString() }
                                .mapValues { (_, list) ->
                                    list.associate { it.week to it.toGradeState() }
                                }
                            _state.update { it.copy(grades = grades) }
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
        _state.update {
            it.copy(
                selectedClassId = classId,
                students = emptyList(),
                grades = emptyMap(),
                averageOverrides = emptyMap(),
                editLog = emptyList(),
                pendingAction = null,
                lastParseResult = null,
                feedback = null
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
                    loaded = runCatching { WhisperEngine.fromAsset(appContext, path) }
                        .getOrNull()
                    if (loaded != null) break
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
                        voiceEngineError = "موديل الصوت مش متاح على الجهاز ده؛ " +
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
        runCatching { recorder.start() }
            .onSuccess { _state.update { it.copy(isRecording = true) } }
            .onFailure { e ->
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
        _state.update { it.copy(isRecording = false, isTranscribing = true) }
        viewModelScope.launch {
            engineLoadJob?.join()
            val engine = speechEngine
            if (engine == null || pcm.isEmpty()) {
                _state.update {
                    it.copy(
                        isTranscribing = false,
                        keyboardMode = true,
                        feedback = CommandFeedback(
                            title = if (pcm.isEmpty()) "مسمعتش حاجة" else "محرك الصوت مش جاهز",
                            detail = "جرّب تاني واتكلم قريب من المايك، أو اكتب الأمر.",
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

    private fun handleParseResult(result: ParseResult) {
        when (result) {
            is ParseResult.Record -> {
                val student = result.student
                if (student == null) return needStudentsFirst(result.rawName)
                preparePending(
                    student, result.week, GradeState.Recorded(result.value),
                    verb = "تسجيل درجة"
                )
            }
            is ParseResult.RecordAbsence -> {
                val student = result.student
                if (student == null) return needStudentsFirst(result.rawName)
                preparePending(student, result.week, GradeState.Absent, verb = "تسجيل غياب")
            }
            is ParseResult.Edit -> resolveTarget(result.target) { entry ->
                val newState = editValueToState(result.newValue)
                preparePending(
                    studentId = entry.studentId, studentName = entry.studentName,
                    week = entry.week, newState = newState, verb = "تعديل"
                )
            }
            is ParseResult.Delete -> resolveTarget(result.target) { entry ->
                preparePending(
                    studentId = entry.studentId, studentName = entry.studentName,
                    week = entry.week, newState = GradeState.Deleted,
                    verb = "مسح", isDelete = true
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
                    val corrected = pending.copy(
                        newState = editValueToState(result.newValue),
                        isDelete = false
                    )
                    val described = corrected.copy(description = describePending(corrected))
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
                detail = "الأمر ناقصه الدرجة (أو غايب).",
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
                    GradeInvalidReason.OUT_OF_RANGE ->
                        "الدرجة لازم تكون من صفر لحد ${formatGrade(_state.value.maxScore)} " +
                            "(النهاية العظمى). مش هاقصّها ولا أقرّبها."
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

    private fun editValueToState(value: EditValue): GradeState = when (value) {
        is EditValue.Score -> GradeState.Recorded(value.value)
        EditValue.Absence -> GradeState.Absent
        EditValue.Cleared -> GradeState.Unrecorded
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
                            _state.value.gradeOf(student.id, target.week)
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
                                _state.value.gradeOf(studentId.toString(), week)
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
        newState: GradeState,
        verb: String,
        isDelete: Boolean = false
    ) = preparePending(student.id, student.name, week, newState, verb, isDelete)

    private fun preparePending(
        studentId: String,
        studentName: String,
        week: Int,
        newState: GradeState,
        verb: String,
        isDelete: Boolean = false
    ) {
        val previous = _state.value.gradeOf(studentId, week)
        val pending = PendingAction(
            studentId = studentId,
            studentName = studentName,
            week = week,
            newState = newState,
            previousState = previous,
            description = "",
            isDelete = isDelete
        ).let { it.copy(description = "$verb: " + describePending(it)) }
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

    private fun describePending(p: PendingAction): String {
        val newText = when (val s = p.newState) {
            is GradeState.Recorded -> "درجة ${formatGrade(s.value)} من ${formatGrade(_state.value.maxScore)}"
            GradeState.Absent -> "غائب"
            GradeState.Unrecorded -> "غير مرصود (—)"
            GradeState.Deleted -> "مسح الدرجة"
        }
        return "${p.studentName}، الأسبوع ${p.week}: " +
            "من «${gradeStateText(p.previousState)}» إلى «$newText»"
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
                when (val newState = pending.newState) {
                    is GradeState.Recorded ->
                        repository.recordGrade(studentIdLong, pending.week, newState.value)
                    GradeState.Absent ->
                        repository.recordAbsence(studentIdLong, pending.week)
                    GradeState.Deleted, GradeState.Unrecorded ->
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
                    pending.studentId, pending.studentName, pending.week, pending.newState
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
            val done = runCatching { repository.undoLast() }.getOrNull()
                is UndoResult.Undone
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
            val state = s.gradeOf(student.id, result.week)
            feedback(
                title = "${student.name} — الأسبوع ${result.week}: ${gradeStateText(state)}",
                nextStep = "قول «متوسط ${student.name}» للمتوسط، أو أمر جديد."
            )
            speakIfEnabled(
                "${student.name} الأسبوع ${result.week} ${gradeStateText(state)}"
            )
        } else {
            val avg = s.computedAverageOf(student.id)
            val override = s.averageOverrideOf(student.id)
            val current = s.gradeOf(student.id, s.currentWeek)
            feedback(
                title = "${student.name}: الأسبوع الحالي ${s.currentWeek} = " +
                    gradeStateText(current),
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

    /** إدخال يدوي من جدول الدرجات: يمر بنفس التأكيد قبل الحفظ. */
    fun prepareManualGrade(student: Student, week: Int, newState: GradeState) {
        preparePending(
            student, week, newState,
            verb = "إدخال يدوي",
            isDelete = newState is GradeState.Deleted
        )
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

    /** استيراد CSV عبر المستودع: الاسم أول عمود، والعنوان يُتخطى، والفاسد يُبلَّغ. */
    fun importStudentsCsv(csvText: String) {
        val classId = _state.value.selectedClassId ?: return
        if (csvText.isBlank()) {
            showMessage("ملف CSV فاضي أو مفيهوش أسماء.")
            return
        }
        viewModelScope.launch {
            runCatching { repository.importCsv(classId, csvText) }
                .onSuccess { result ->
                    val skipped = if (result.skippedLines.isEmpty()) {
                        ""
                    } else {
                        " واتخطت أسطر: ${result.skippedLines.joinToString("، ")}"
                    }
                    showMessage("اتستورد ${result.imported} طالب$skipped")
                }
                .onFailure { showMessage("الاستيراد فشل: ${it.message}") }
        }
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
                    grades = s.allowedGradesOf(student.id)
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
                            BackupGrade(
                                week = grade.week,
                                state = grade.toGradeState(),
                                updatedAtMillis = grade.updatedAt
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
                        val gradeEntity = when (val state = backupGrade.state) {
                            is GradeState.Recorded -> GradeEntity(
                                studentId = studentId, week = backupGrade.week,
                                value = state.value, isAbsent = false,
                                updatedAt = backupGrade.updatedAtMillis
                                    .takeIf { it > 0 } ?: now
                            )
                            GradeState.Absent -> GradeEntity(
                                studentId = studentId, week = backupGrade.week,
                                value = null, isAbsent = true,
                                updatedAt = backupGrade.updatedAtMillis
                                    .takeIf { it > 0 } ?: now
                            )
                            GradeState.Deleted -> GradeEntity(
                                studentId = studentId, week = backupGrade.week,
                                value = null, isAbsent = false,
                                updatedAt = backupGrade.updatedAtMillis
                                    .takeIf { it > 0 } ?: now,
                                deletedAt = backupGrade.updatedAtMillis
                                    .takeIf { it > 0 } ?: now
                            )
                            GradeState.Unrecorded -> null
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
        fun valueText(value: Double?, absent: Boolean?, deletedAt: Long?): String = when {
            deletedAt != null -> "ممسوح"
            absent == true -> "غائب"
            value != null -> formatGrade(value)
            else -> "غير مرصود"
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
            "$opText: من «${valueText(oldValue, oldIsAbsent, oldDeletedAt)}» " +
                "إلى «${valueText(newValue, newIsAbsent, newDeletedAt)}»"
        } + if (undoneAt != null) " (اتتراجع عنها)" else ""
        return EditLogEntry(
            id = id,
            timestampMillis = timestamp,
            description = description,
            studentName = studentName,
            week = week
        )
    }
}
