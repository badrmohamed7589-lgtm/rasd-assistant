package com.rasd.assistant.data

import androidx.room.withTransaction
import com.rasd.assistant.domain.AllowedWeeks
import com.rasd.assistant.domain.ArabicText
import com.rasd.assistant.domain.AverageCalculator
import com.rasd.assistant.domain.AverageResult
import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.ClassConfig
import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.GradeComponent
import com.rasd.assistant.domain.WeekGrade
import com.rasd.assistant.domain.EditValue
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.GradeValidation
import com.rasd.assistant.domain.Student
import com.rasd.assistant.domain.WeeksConfig
import com.rasd.assistant.domain.validateComponent
import com.rasd.assistant.domain.validateGrade
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** نتيجة عملية كتابة على درجة. */
sealed class WriteResult {
    /** طُبّقت الكتابة وسُجّلت في edit_log برقم [logId] ونوع [opType]. */
    data class Applied(val grade: GradeEntity, val logId: Long, val opType: String) : WriteResult()

    /** لم يتغير شيء (نفس القيمة، أو مسح/استرجاع بلا صف مناسب) ولم يُكتب سجل. */
    data class NoChange(val reason: String) : WriteResult()
}

/** نتيجة التراجع عن آخر عملية. */
sealed class UndoResult {
    /**
     * تُراجع عن [log]. [applied] = false تعني أن الطالب لم يعد موجودًا
     * (حُذف بعد العملية) فعُلّم السجل متراجعًا عنه دون تطبيق، حتى لا يسدّ المكدّس.
     */
    data class Undone(val log: EditLogEntity, val applied: Boolean) : UndoResult()

    /** لا عملية غير متراجع عنها داخل نافذة التراجع. */
    object NothingToUndo : UndoResult()
}

/** نتيجة استيراد CSV: ما دخل فعلًا وأرقام الأسطر المتخطاة (1-based). */
data class CsvImportResult(val imported: Int, val skippedLines: List<Int>)

/**
 * متوسط طالب كما يُعرض: [computed] من الدرجات والمقسوم عليه الفعلي،
 * و[override] تعديل يدوي إن وُجد يسبق المحسوب في العرض والتصدير
 * (مميزًا بعلامة «*») دون تغيير الدرجات أو المجموع.
 */
data class DisplayedAverage(
    val computed: AverageResult,
    val override: Double?
) {
    val displayed: Double get() = override ?: computed.average
    val isOverridden: Boolean get() = override != null
}

/**
 * مستودع البيانات: كل كتابة على درجة عملية transaction واحدة تشمل تحديث الصف
 * وكتابة edit_log بالقيم القديمة/الجديدة وعلامة الغياب وحالة المسح معًا،
 * فلا توجد كتابة بلا سجل ولا سجل بلا كتابة.
 *
 * قواعد ثابتة:
 * - أسبوع خارج قائمة الأسابيع المسموحة في الإعدادات ([allowedWeeks]،
 *   افتراضيها [AllowedWeeks.weeks]) أو درجة خارج [0, maxScore] أو ليست بخطوة 0.5:
 *   رفض بـIllegalArgumentException كما هو، بلا قصّ ولا تقريب صامت.
 * - الخانات الثلاث (تقييم 20 + واجب 10 + مواظبة 10 = مجموع 40):
 *   كل خانة تُتحقق ضد حدها وخطوة 0.5، و[value] المخزن مجموع الخانات
 *   الحاضرة تلقائيًا. رصد خانات يدمج فوق الحاضر ولا يصفّر غير المذكور.
 *   المجموع القديم بلا خانات (legacyTotalOnly) يبقى كما هو حتى يُرصد
 *   فوقه: أول رصد خانات فوقه يستبدله بالخانات المذكورة (المجموع القديم
 *   محفوظ في edit_log وقابل للتراجع)، ورصد مجموع صريح فوق خانات
 *   يستبدلها بمجموع معلَّم. الواجهة تؤكد قبل أي استبدال كهذا.
 * - المسح ناعم فقط؛ الحذف الفيزيائي الوحيد تنظيف السلة بعد مدة الاحتفاظ.
 * - إعادة الرصد على صف ممسوح تستعيد نفس الصف (الفهرس الفريد) وتُسجَّل RESTORE.
 * - كتابة نفس القيمة الحالية NoChange بلا سجل، حتى لا يتلوث مكدّس التراجع.
 *
 * [clock] قابلة للحقن لاختبار نافذة التراجع ومدة السلة دون انتظار حقيقي.
 */
class RasdRepository(
    private val db: RasdDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val classDao get() = db.classDao()
    private val studentDao get() = db.studentDao()
    private val gradeDao get() = db.gradeDao()
    private val editLogDao get() = db.editLogDao()
    private val settingsDao get() = db.settingsDao()
    private val averageOverrideDao get() = db.averageOverrideDao()

    // ------------------------------------------------------------------ بذر وإعدادات

    /**
     * أول تشغيل: 3 فصول افتراضية بنهاية عظمى 40 إن لم توجد فصول، وصف إعدادات
     * إن غاب، والفصل النشط = الأول. آمنة للاستدعاء في كل بدء (لا تكرر شيئًا).
     */
    suspend fun ensureSeeded(): List<ClassEntity> = db.withTransaction {
        val now = clock()
        var classes = classDao.getAll()
        if (classes.isEmpty()) {
            listOf("فصل 1", "فصل 2", "فصل 3").forEach { name ->
                classDao.insert(
                    ClassEntity(
                        name = name,
                        maxScore = ClassConfig.DEFAULT_MAX_SCORE,
                        currentWeek = null,
                        createdAt = now
                    )
                )
            }
            classes = classDao.getAll()
        }
        if (settingsDao.get() == null) {
            settingsDao.upsert(SettingsEntity(activeClassId = classes.firstOrNull()?.id))
        }
        classes
    }

    fun observeSettings(): Flow<SettingsEntity?> = settingsDao.observe()

    suspend fun getSettings(): SettingsEntity = settingsDao.get() ?: SettingsEntity()

    suspend fun updateSettings(transform: (SettingsEntity) -> SettingsEntity) {
        db.withTransaction {
            val current = settingsDao.get() ?: SettingsEntity()
            val next = transform(current).copy(id = 1)
            require(next.undoWindowSec > 0) { "نافذة التراجع يجب أن تكون موجبة" }
            require(next.trashRetentionDays > 0) { "مدة السلة يجب أن تكون موجبة" }
            require(next.dictationSpeed in 0.5f..2.0f) { "سرعة الإملاء خارج 0.5–2.0" }
            require(next.divisorOverride == null || next.divisorOverride > 0) {
                "المقسوم عليه يجب أن يكون أكبر من صفر أو تلقائيًا"
            }
            require(AverageRounding.entries.any { it.name == next.averageRounding }) {
                "طريقة تقريب غير معروفة: ${next.averageRounding}"
            }
            // أي كتابة إعدادات تُطبّع قائمة الأسابيع (ترتيب/تكرار) وتتحقق
            // منها، فلا تُحفظ قائمة فاسدة أبدًا ولا ينهار الحفظ لترتيب عابر.
            settingsDao.upsert(
                next.copy(allowedWeeksCsv = normalizeAllowedWeeksCsv(next.allowedWeeksCsv))
            )
        }
    }

    suspend fun setActiveClass(classId: Long?) {
        db.withTransaction {
            if (settingsDao.get() == null) settingsDao.upsert(SettingsEntity())
            settingsDao.setActiveClass(classId)
        }
    }

    // ------------------------------------------------------------------ أسابيع مسموحة

    /**
     * قائمة الأسابيع المسموح الرصد فيها حاليًا من الإعدادات.
     * لو فسدت القيمة المحفوظة (لا يحدث عبر [setAllowedWeeks]/[updateSettings]
     * لأنهما يتحققان قبل الحفظ) نرجع للافتراضية بدل إسقاط الشاشات.
     */
    suspend fun allowedWeeks(): List<Int> =
        WeeksConfig.parse(getSettings().allowedWeeksCsv).weeks

    /** نفس القائمة حيّة: تتحدث فور تعديل الإعدادات، لشبكة الدرجات والمتوسطات. */
    fun observeAllowedWeeks(): Flow<List<Int>> =
        settingsDao.observe().map { settings ->
            WeeksConfig.parse(settings?.allowedWeeksCsv).weeks
        }

    /**
     * ضبط قائمة الأسابيع المسموحة بعد تحقق [WeeksConfig]
     * (غير فارغة، فريدة، مرتبة، كلها 1..52؛ غير ذلك IllegalArgumentException).
     *
     * حذف أسبوع من القائمة لا يمسّ أي صف درجة: درجاته تبقى محفوظة،
     * وتُستبعد من المتوسط والتصدير ما دام خارج القائمة، وتعود كما كانت
     * لو أُعيد إليها. تنبيه الواجهة قبل الحذف بعدد الدرجات المتأثرة
     * عبر [countRecordedGradesInWeek].
     */
    suspend fun setAllowedWeeks(weeks: List<Int>) {
        val config = WeeksConfig(weeks)
        db.withTransaction {
            val current = settingsDao.get() ?: SettingsEntity()
            settingsDao.upsert(current.copy(allowedWeeksCsv = config.serialize()))
        }
    }

    /**
     * عدد الدرجات غير الممسوحة (مرصودة أو غياب) في [week] عبر كل الفصول،
     * لتنبيه «هذا الأسبوع له N درجة» قبل حذفه من القائمة المسموحة.
     * لا يتحقق أن الأسبوع مسموح حاليًا؛ يعمل لأي أسبوع.
     */
    suspend fun countRecordedGradesInWeek(week: Int): Int =
        gradeDao.countActiveInWeek(week)

    // ------------------------------------------------------------------ مقسوم عليه وتقريب

    /**
     * المقسوم عليه الفعلي للمتوسط: اليدوي من الإعدادات إن ضُبط،
     * وإلا عدد الأسابيع المسموحة الحالي (تلقائي يتبع القائمة).
     */
    suspend fun averageDivisor(): Int {
        val settings = getSettings()
        return settings.divisorOverride?.takeIf { it > 0 }
            ?: WeeksConfig.parse(settings.allowedWeeksCsv).weeks.size
    }

    /** المقسوم عليه اليدوي كما هو مضبوط، أو null إن كان تلقائيًا. */
    suspend fun divisorOverride(): Int? = getSettings().divisorOverride

    /**
     * ضبط المقسوم عليه اليدوي مستقلًا عن قائمة الأسابيع:
     * قيمة موجبة، أو null للعودة للتلقائي (عدد الأسابيع المسموحة).
     */
    suspend fun setDivisorOverride(divisor: Int?) {
        require(divisor == null || divisor > 0) {
            "المقسوم عليه يجب أن يكون أكبر من صفر أو تلقائيًا"
        }
        db.withTransaction {
            val current = settingsDao.get() ?: SettingsEntity()
            settingsDao.upsert(current.copy(divisorOverride = divisor))
        }
    }

    /** طريقة تقريب عرض/نطق المتوسط الحالية (للعرض فقط). */
    suspend fun averageRounding(): AverageRounding =
        AverageRounding.fromName(getSettings().averageRounding)

    suspend fun setAverageRounding(rounding: AverageRounding) {
        db.withTransaction {
            val current = settingsDao.get() ?: SettingsEntity()
            settingsDao.upsert(current.copy(averageRounding = rounding.name))
        }
    }

    /** لقطة واحدة متسقة: الأسابيع المسموحة والمقسوم عليه الفعلي من نفس الإعدادات. */
    private fun weeksAndDivisor(settings: SettingsEntity): Pair<List<Int>, Int> {
        val weeks = WeeksConfig.parse(settings.allowedWeeksCsv).weeks
        val divisor = settings.divisorOverride?.takeIf { it > 0 } ?: weeks.size
        return weeks to divisor
    }

    // ------------------------------------------------------------------ متوسط يدوي (override)

    /** المتوسط اليدوي لطالب إن وُجد، وإلا null (يُعرض المحسوب). */
    suspend fun averageOverride(studentId: Long): Double? =
        averageOverrideDao.get(studentId)?.value

    /** كل الـoverrides لطالب ← قيمة، للتصدير والنسخ الاحتياطي. */
    suspend fun averageOverridesByStudent(): Map<Long, AverageOverrideEntity> =
        averageOverrideDao.getAll().associateBy { it.studentId }

    fun observeAverageOverrides(classId: Long): Flow<Map<Long, Double>> =
        averageOverrideDao.observeByClass(classId)
            .map { list -> list.associate { it.studentId to it.value } }

    /**
     * تعديل متوسط طالب يدويًا أو إلغاؤه: [value] قيمة غير سالبة محدودة
     * تسبق المحسوب في العرض والتصدير، أو null للإلغاء والعودة للمحسوب.
     * الدرجات والمجموع لا يُمسّان. كل تغيير فعلي يُسجَّل في edit_log
     * بنوع [EditOp.AVERAGE_OVERRIDE] (old/new = قيمة الـoverride قبل/بعد،
     * null = لا override) في نفس الـtransaction، ويقبل التراجع.
     * يرجع true إن تغيّر شيء فعلًا، وfalse إن كانت نفس القيمة الحالية.
     */
    suspend fun setAverageOverride(studentId: Long, value: Double?): Boolean =
        db.withTransaction {
            require(value == null || (value.isFinite() && value >= 0.0)) {
                "المتوسط اليدوي يجب أن يكون رقمًا غير سالب"
            }
            val student = requireStudent(studentId)
            val old = averageOverrideDao.get(studentId)?.value
            if (old == value) return@withTransaction false
            val now = clock()
            applyAverageOverride(student, value, now)
            editLogDao.insert(
                EditLogEntity(
                    classId = student.classId,
                    studentId = studentId,
                    gradeId = null,
                    week = null,
                    opType = EditOp.AVERAGE_OVERRIDE,
                    oldValue = old,
                    oldIsAbsent = null,
                    newValue = value,
                    newIsAbsent = null,
                    timestamp = now
                )
            )
            true
        }

    /** كتابة/حذف صف الـoverride بلا سجل؛ التسجيل مسؤولية المستدعي. */
    private suspend fun applyAverageOverride(
        student: StudentEntity,
        value: Double?,
        now: Long
    ) {
        if (value == null) {
            averageOverrideDao.delete(student.id)
        } else {
            averageOverrideDao.upsert(
                AverageOverrideEntity(studentId = student.id, value = value, updatedAt = now)
            )
        }
    }

    /**
     * تطبيع CSV أسابيع قادم من كتابة إعدادات عامة: ترتيب وإزالة تكرار،
     * مع رفض الفارغ/غير الرقمي/خارج 1..52 بـIllegalArgumentException.
     * (القراءة متساهلة عبر WeeksConfig.parse؛ الكتابة صارمة هنا وفي
     * [setAllowedWeeks] حتى لا تُحفظ قائمة فاسدة أصلًا.)
     */
    private fun normalizeAllowedWeeksCsv(csv: String): String {
        val weeks = csv.split(",").map { part ->
            part.trim().toIntOrNull()
                ?: throw IllegalArgumentException("قائمة أسابيع فاسدة: «$csv»")
        }
        return WeeksConfig(weeks.distinct().sorted()).serialize()
    }

    // ------------------------------------------------------------------ فصول

    fun observeClasses(): Flow<List<ClassEntity>> = classDao.observeAll()

    suspend fun getClasses(): List<ClassEntity> = classDao.getAll()

    suspend fun createClass(
        name: String,
        maxScore: Double = ClassConfig.DEFAULT_MAX_SCORE
    ): Long {
        require(name.isNotBlank()) { "اسم الفصل فارغ" }
        require(maxScore > 0.0) { "النهاية العظمى يجب أن تكون أكبر من صفر" }
        return classDao.insert(
            ClassEntity(name = name.trim(), maxScore = maxScore, createdAt = clock())
        )
    }

    /**
     * حذف فصل نهائيًا (cascade للطلاب والدرجات). لا يُستدعى إلا بعد
     * تأكيد مزدوج ونسخة احتياطية في VM. يمنع حذف آخر فصل.
     */
    suspend fun deleteClass(classId: Long): Boolean = db.withTransaction {
        val all = classDao.getAll()
        val target = all.firstOrNull { it.id == classId } ?: return@withTransaction false
        require(all.size > 1) { "لازم يفضل فصل واحد على الأقل" }
        classDao.delete(target)
        true
    }

    /** تحديث فصل (اسم/نهاية عظمى/أسبوع حالي) مع التحقق من الأسبوع المسموح. */
    suspend fun updateClass(clazz: ClassEntity) {
        require(clazz.name.isNotBlank()) { "اسم الفصل فارغ" }
        require(clazz.maxScore > 0.0) { "النهاية العظمى يجب أن تكون أكبر من صفر" }
        clazz.currentWeek?.let { requireWeek(it) }
        classDao.update(clazz.copy(name = clazz.name.trim()))
    }

    // ------------------------------------------------------------------ طلاب

    fun observeStudents(classId: Long): Flow<List<StudentEntity>> =
        studentDao.observeByClass(classId)

    /** طلاب الفصل كنموذج domain بترتيب الكشف، جاهزون لمحلل الأوامر والمطابقة. */
    fun observeDomainStudents(classId: Long): Flow<List<Student>> =
        studentDao.observeByClass(classId).map { list -> list.map { it.toDomain() } }

    suspend fun getStudents(classId: Long): List<StudentEntity> = studentDao.getByClass(classId)

    suspend fun getStudent(studentId: Long): StudentEntity? = studentDao.getById(studentId)

    /** بحث جزئي بالاسم بعد التطبيع (همزات/ة/ى/أرقام هندية لا تعيق البحث). */
    suspend fun searchStudents(classId: Long, rawQuery: String): List<StudentEntity> {
        val normalized = ArabicText.normalize(rawQuery)
        if (normalized.isEmpty()) return studentDao.getByClass(classId)
        val escaped = normalized
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        return studentDao.searchNormalized(classId, escaped)
    }

    suspend fun addStudent(
        classId: Long,
        name: String,
        aliases: List<String> = emptyList()
    ): Long = db.withTransaction {
        require(name.isNotBlank()) { "اسم الطالب فارغ" }
        requireClass(classId)
        val seat = (studentDao.maxSeatNumber(classId) ?: 0) + 1
        studentDao.insert(
            StudentEntity(
                classId = classId,
                name = name.trim(),
                normalizedName = ArabicText.normalize(name),
                aliasesJoined = joinAliases(aliases),
                seatNumber = seat,
                active = true
            )
        )
    }

    /**
     * إضافة بالجملة من قائمة أسماء مرتبة كما في الكشف: رقم الجلوس تسلسلي
     * بدءًا من بعد آخر رقم موجود، والأسطر الفارغة تُتخطى. الأسماء المكررة
     * مسموحة (طالبان بنفس الاسم يميّزهما رقم الجلوس) فلا حذف تكرار هنا.
     */
    suspend fun addStudentsBulk(classId: Long, names: List<String>): List<Long> =
        db.withTransaction {
            requireClass(classId)
            val clean = names.map { it.trim() }.filter { it.isNotEmpty() }
            var seat = (studentDao.maxSeatNumber(classId) ?: 0) + 1
            val entities = clean.map { name ->
                StudentEntity(
                    classId = classId,
                    name = name,
                    normalizedName = ArabicText.normalize(name),
                    aliasesJoined = "",
                    seatNumber = seat++,
                    active = true
                )
            }
            if (entities.isEmpty()) emptyList() else studentDao.insertAll(entities)
        }

    /**
     * استيراد CSV نصي بسيط. صيغة كل سطر:
     * `الاسم` أو `الاسم,رقم الجلوس` أو `الاسم,رقم الجلوس,بديل1|بديل2`
     * - الفاصل فاصلة، أو فاصلة منقوطة إن لم توجد فاصلة في السطر (تصدير Excel العربي).
     * - الحقول بين علامتي تنصيص مدعومة، و"" داخلها علامة تنصيص حرفية.
     * - سطر عنوان أول (name / الاسم) يُتخطى، والأرقام الهندية في رقم الجلوس مقبولة.
     * - بلا رقم جلوس: تسلسلي بعد أكبر رقم موجود/مستورد. الأسطر الفاسدة تُتخطى
     *   وتُبلَّغ أرقامها في النتيجة، والباقي يدخل في transaction واحدة.
     */
    suspend fun importCsv(classId: Long, csvText: String): CsvImportResult =
        db.withTransaction {
            requireClass(classId)
            var nextSeat = (studentDao.maxSeatNumber(classId) ?: 0) + 1
            val entities = mutableListOf<StudentEntity>()
            val skipped = mutableListOf<Int>()
            var firstContentLine = true
            csvText.lines().forEachIndexed { index, rawLine ->
                val lineNo = index + 1
                val line = rawLine.trim().trimStart('\uFEFF')
                if (line.isEmpty()) return@forEachIndexed
                val delimiter = if (',' in line) ',' else ';'
                val fields = parseCsvLine(line, delimiter).map { it.trim() }
                val name = fields.getOrNull(0).orEmpty()
                val isFirst = firstContentLine
                firstContentLine = false
                if (isFirst && ArabicText.normalize(name).lowercase() in CSV_HEADER_NAMES) {
                    return@forEachIndexed
                }
                if (name.isEmpty()) {
                    skipped += lineNo
                    return@forEachIndexed
                }
                val seatField = fields.getOrNull(1)?.takeIf { it.isNotEmpty() }
                val seat = if (seatField == null) {
                    nextSeat
                } else {
                    ArabicText.normalizeDigits(seatField).toIntOrNull()?.takeIf { it > 0 }
                        ?: run {
                            skipped += lineNo
                            return@forEachIndexed
                        }
                }
                if (seat >= nextSeat) nextSeat = seat + 1
                val aliases = fields.getOrNull(2)
                    ?.split('|')?.map { it.trim() }?.filter { it.isNotEmpty() }
                    ?: emptyList()
                entities += StudentEntity(
                    classId = classId,
                    name = name,
                    normalizedName = ArabicText.normalize(name),
                    aliasesJoined = joinAliases(aliases),
                    seatNumber = seat,
                    active = true
                )
            }
            if (entities.isNotEmpty()) studentDao.insertAll(entities)
            CsvImportResult(imported = entities.size, skippedLines = skipped)
        }

    suspend fun setStudentActive(studentId: Long, active: Boolean) =
        studentDao.setActive(studentId, active)

    // ------------------------------------------------------------------ درجات: قراءة

    /** كل درجات فصل (بما فيها الممسوحة) لعرض الكشف وتمييز الممسوح. */
    fun observeGrades(classId: Long): Flow<List<GradeEntity>> =
        gradeDao.observeAllForClass(classId)

    fun observeActiveGrades(classId: Long): Flow<List<GradeEntity>> =
        gradeDao.observeActiveForClass(classId)

    suspend fun getGrade(studentId: Long, week: Int): GradeEntity? {
        requireWeek(week)
        return gradeDao.get(studentId, week)
    }

    /** حالة درجة طالب/أسبوع كما يراها domain (بلا صف = غير مرصود). */
    suspend fun getGradeState(studentId: Long, week: Int): GradeState =
        getGrade(studentId, week)?.toGradeState() ?: GradeState.Unrecorded

    /** حالة أسبوع كاملة بثلاث خانات (بلا صف = غير مرصود). */
    suspend fun getWeekGrade(studentId: Long, week: Int): WeekGrade =
        getGrade(studentId, week)?.toWeekGrade() ?: WeekGrade.UNRECORDED

    /**
     * حالات أسابيع فصل كاملة حيّة: studentId ← (week ← WeekGrade)،
     * بما فيها الممسوحة لتمييزها بصريًا. أساس شبكة الخانات في الواجهة.
     */
    fun observeWeekGrades(classId: Long): Flow<Map<Long, Map<Int, WeekGrade>>> =
        gradeDao.observeAllForClass(classId).map { grades ->
            grades.groupBy { it.studentId }
                .mapValues { (_, list) -> list.associate { it.week to it.toWeekGrade() } }
        }

    /**
     * متوسط طالب المحسوب: المجموع ÷المقسوم عليه الفعلي (يدوي من
     * الإعدادات أو عدد الأسابيع المسموحة تلقائيًا)، والمرصود فقط،
     * بحساب domain لا SQL. درجات أسبوع محذوف من القائمة مستبعدة من
     * الحساب وباقية محفوظة. الـoverride اليدوي لا يدخل هنا؛ انظر
     * [displayedAverageForStudent].
     */
    suspend fun averageForStudent(studentId: Long): AverageResult {
        val (weeks, divisor) = weeksAndDivisor(getSettings())
        val states = gradeDao.getAllForStudent(studentId)
            .associate { it.week to it.toWeekGrade() }
        return AverageCalculator.computeWeekGrades(states, weeks, divisor)
    }

    /** متوسط طالب كما يُعرض: المحسوب مع الـoverride اليدوي إن وُجد. */
    suspend fun displayedAverageForStudent(studentId: Long): DisplayedAverage =
        DisplayedAverage(
            computed = averageForStudent(studentId),
            override = averageOverride(studentId)
        )

    /**
     * متوسطات فصل كامل المحسوبة حيّة: studentId ← AverageResult، تتحدث
     * مع أي كتابة درجة أو تعديل الأسابيع المسموحة أو المقسوم عليه.
     */
    fun observeAverages(classId: Long): Flow<Map<Long, AverageResult>> =
        combine(
            studentDao.observeByClass(classId),
            gradeDao.observeAllForClass(classId),
            settingsDao.observe()
        ) { students, grades, settings ->
            val (weeks, divisor) = weeksAndDivisor(settings ?: SettingsEntity())
            val byStudent = grades.groupBy { it.studentId }
            students.associate { student ->
                val states = byStudent[student.id].orEmpty()
                    .associate { it.week to it.toWeekGrade() }
                student.id to AverageCalculator.computeWeekGrades(states, weeks, divisor)
            }
        }

    /** متوسطات فصل كما تُعرض حيّة، بالـoverrides اليدوية. */
    fun observeDisplayedAverages(classId: Long): Flow<Map<Long, DisplayedAverage>> =
        combine(
            observeAverages(classId),
            observeAverageOverrides(classId)
        ) { averages, overrides ->
            averages.mapValues { (studentId, computed) ->
                DisplayedAverage(computed = computed, override = overrides[studentId])
            }
        }

    // ------------------------------------------------------------------ درجات: كتابة

    /**
     * رصد مجموع الأسبوع كله بلا خانات (مجموع معلَّم legacyTotalOnly).
     * على صف ممسوح يستعيده، وفوق خانات مرصودة يستبدلها بالمجموع
     * (الخانات السابقة في edit_log وقابلة للتراجع؛ تأكيد الواجهة قبلها).
     */
    suspend fun recordGrade(studentId: Long, week: Int, value: Double): WriteResult =
        writeGrade(
            studentId, week,
            GradeSnapshot(
                value = value, isAbsent = false, deletedAt = null,
                legacyTotalOnly = true
            )
        )

    /** رصد غياب الأسبوع كله، بلا خانات ولا مجموع. */
    suspend fun recordAbsence(studentId: Long, week: Int): WriteResult =
        writeGrade(studentId, week, GradeSnapshot(value = null, isAbsent = true, deletedAt = null))

    /**
     * رصد خانات مذكورة (واحدة أو أكثر) بدمجها فوق خانات الأسبوع
     * الحالية: غير المذكور يبقى كما هو، والمجموع يُحسب تلقائيًا.
     * فوق غياب أو صف ممسوح أو مجموع قديم بلا خانات تبدأ الخانات من
     * المذكور فقط (القديم محفوظ في edit_log وقابل للتراجع).
     * كل خانة تُتحقق ضد حدها (20/10/10) وخطوة 0.5 قبل الكتابة.
     */
    suspend fun recordComponents(
        studentId: Long,
        week: Int,
        components: ComponentScores
    ): WriteResult = db.withTransaction {
        requireWeek(week)
        require(!components.isEmpty) { "لا خانات مذكورة للرصد" }
        val student = requireStudent(studentId)
        require(student.active) { "الطالب غير نشط، لا رصد جديد له" }
        for (component in GradeComponent.entries) {
            val value = components[component] ?: continue
            when (val validation = validateComponent(value, component)) {
                is GradeValidation.Valid -> Unit
                is GradeValidation.Invalid -> throw IllegalArgumentException(
                    "درجة ${component.arabicName} مرفوضة: $value (${validation.reason}) " +
                        "وحدها ${component.maxScore}"
                )
            }
        }
        val existing = gradeDao.get(studentId, week)
        val current = existing?.takeIf { it.deletedAt == null && !it.isAbsent }
            ?.componentScores() ?: ComponentScores.EMPTY
        val merged = current.mergedWith(components)
        applySnapshot(
            student = student,
            week = week,
            target = GradeSnapshot.fromComponents(merged),
            forcedOp = null
        )
    }

    /**
     * رصد/تعديل خانة بعينها، أو مسحها بـ[value] = null مع إبقاء باقي
     * خانات الأسبوع. مسح آخر خانة حاضرة يمسح الأسبوع ناعمًا للسلة
     * (يصبح غير مرصود وقابلًا للاسترجاع). مسح خانة غير حاضرة NoChange.
     */
    suspend fun recordComponent(
        studentId: Long,
        week: Int,
        component: GradeComponent,
        value: Double?
    ): WriteResult {
        if (value != null) {
            return recordComponents(studentId, week, ComponentScores.of(component, value))
        }
        return db.withTransaction {
            requireWeek(week)
            val student = requireStudent(studentId)
            val existing = gradeDao.get(studentId, week)
            if (existing == null || existing.deletedAt != null || existing.isAbsent ||
                existing.componentScores()[component] == null
            ) {
                return@withTransaction WriteResult.NoChange(
                    "خانة ${component.arabicName} غير مرصودة أصلًا"
                )
            }
            val remaining = existing.componentScores().with(component, null)
            if (remaining.isEmpty) {
                applySnapshot(
                    student = student,
                    week = week,
                    target = existing.snapshot().copy(deletedAt = clock()),
                    forcedOp = EditOp.DELETE,
                    allowInactiveStudent = true
                )
            } else {
                applySnapshot(
                    student = student,
                    week = week,
                    target = GradeSnapshot.fromComponents(remaining),
                    forcedOp = null,
                    allowInactiveStudent = true
                )
            }
        }
    }

    /** مسح خانة بعينها (اختصار [recordComponent] بقيمة null). */
    suspend fun clearComponent(
        studentId: Long,
        week: Int,
        component: GradeComponent
    ): WriteResult = recordComponent(studentId, week, component, null)

    /**
     * تعديل بقيمة domain: مجموع/خانة/غياب/مسح.
     * [components] عدة خانات معًا (تغلب [newValue] حينها)، و[component]
     * مع [EditValue.Cleared] مسح تلك الخانة فقط، ودرجة خانة واحدة
     * تحمل خانتها في [EditValue.Score.component].
     */
    suspend fun editGrade(
        studentId: Long,
        week: Int,
        newValue: EditValue,
        component: GradeComponent? = null,
        components: ComponentScores? = null
    ): WriteResult = when {
        components != null -> recordComponents(studentId, week, components)
        newValue is EditValue.Score && newValue.component != null ->
            recordComponent(studentId, week, newValue.component, newValue.value)
        newValue is EditValue.Score && component != null ->
            recordComponent(studentId, week, component, newValue.value)
        newValue is EditValue.Score -> recordGrade(studentId, week, newValue.value)
        newValue == EditValue.Absence -> recordAbsence(studentId, week)
        newValue == EditValue.Cleared && component != null ->
            clearComponent(studentId, week, component)
        else -> deleteGrade(studentId, week)
    }

    /** مسح ناعم: الصف وقيمته يبقيان في السلة مدة الاحتفاظ. */
    suspend fun deleteGrade(studentId: Long, week: Int): WriteResult = db.withTransaction {
        requireWeek(week)
        val student = requireStudent(studentId)
        val existing = gradeDao.get(studentId, week)
        if (existing == null || existing.deletedAt != null) {
            return@withTransaction WriteResult.NoChange("لا درجة نشطة لمسحها")
        }
        applySnapshot(
            student = student,
            week = week,
            target = existing.snapshot().copy(deletedAt = clock()),
            forcedOp = EditOp.DELETE,
            allowInactiveStudent = true
        )
    }

    /** استرجاع درجة ممسوحة من السلة بقيمتها المحفوظة. */
    suspend fun restoreGrade(studentId: Long, week: Int): WriteResult = db.withTransaction {
        requireWeek(week)
        val student = requireStudent(studentId)
        val existing = gradeDao.get(studentId, week)
        if (existing == null || existing.deletedAt == null) {
            return@withTransaction WriteResult.NoChange("لا درجة ممسوحة لاسترجاعها")
        }
        applySnapshot(
            student = student,
            week = week,
            target = existing.snapshot().copy(deletedAt = null),
            forcedOp = EditOp.RESTORE,
            allowInactiveStudent = true
        )
    }

    /** استرجاع من السلة برقم الصف مباشرة. */
    suspend fun restoreGradeById(gradeId: Long): WriteResult = db.withTransaction {
        val existing = gradeDao.getById(gradeId)
            ?: return@withTransaction WriteResult.NoChange("الصف غير موجود")
        if (existing.deletedAt == null) {
            return@withTransaction WriteResult.NoChange("الدرجة نشطة أصلًا")
        }
        val student = requireStudent(existing.studentId)
        applySnapshot(
            student = student,
            week = existing.week,
            target = existing.snapshot().copy(deletedAt = null),
            forcedOp = EditOp.RESTORE,
            allowInactiveStudent = true
        )
    }

    /**
     * التراجع عن آخر عملية غير متراجع عنها داخل نافذة الإعدادات (30 ثانية
     * افتراضيًا)، من edit_log نفسه فيعمل بعد قتل العملية. الاستدعاء المتكرر
     * يمشي على مكدّس آخر 20 عملية داخل النافذة، وكل تراجع يُسجَّل UNDO
     * ويعلّم العملية الأصلية بـundoneAt في نفس الـtransaction.
     *
     * التراجع عن إنشاء (لم يكن صف قبلها) مسح ناعم لا حذف فيزيائي، التزامًا
     * بقاعدة «مسح ناعم فقط»؛ القيمة تبقى قابلة للاسترجاع من السلة.
     */
    suspend fun undoLast(): UndoResult = db.withTransaction {
        val now = clock()
        val settings = settingsDao.get() ?: SettingsEntity()
        val since = now - settings.undoWindowSec * 1000L
        val log = editLogDao.undoableStack(since, limit = UNDO_STACK_SIZE).firstOrNull()
            ?: return@withTransaction UndoResult.NothingToUndo

        val studentId = log.studentId
        val week = log.week
        val student = studentId?.let { studentDao.getById(it) }

        // تراجع عن تعديل متوسط يدوي: إعادة قيمة الـoverride السابقة
        // (null = إلغاء والعودة للمحسوب)، بلا أسبوع ولا درجة.
        if (log.opType == EditOp.AVERAGE_OVERRIDE) {
            if (student == null) {
                editLogDao.markUndone(log.id, now)
                return@withTransaction UndoResult.Undone(log, applied = false)
            }
            val currentOverride = averageOverrideDao.get(student.id)?.value
            applyAverageOverride(student, log.oldValue, now)
            editLogDao.insert(
                EditLogEntity(
                    classId = student.classId,
                    studentId = student.id,
                    gradeId = null,
                    week = null,
                    opType = EditOp.UNDO,
                    oldValue = currentOverride,
                    oldIsAbsent = null,
                    newValue = log.oldValue,
                    newIsAbsent = null,
                    timestamp = now
                )
            )
            editLogDao.markUndone(log.id, now)
            return@withTransaction UndoResult.Undone(log, applied = true)
        }

        if (student == null || week == null) {
            // الطالب حُذف بعد العملية: علّمها متراجعًا عنها حتى لا تسدّ المكدّس.
            editLogDao.markUndone(log.id, now)
            return@withTransaction UndoResult.Undone(log, applied = false)
        }

        // الحالة المستهدفة = حالة ما قبل العملية كما سُجّلت بالضبط.
        val target = GradeSnapshot(
            value = log.oldValue,
            isAbsent = log.oldIsAbsent,
            deletedAt = log.oldDeletedAt,
            assessmentScore = log.oldAssessmentScore,
            homeworkScore = log.oldHomeworkScore,
            attendanceScore = log.oldAttendanceScore,
            legacyTotalOnly = log.oldLegacyTotalOnly
        )
        applySnapshot(
            student = student,
            week = week,
            target = target,
            forcedOp = EditOp.UNDO,
            forceLog = true,
            allowInactiveStudent = true
        )
        editLogDao.markUndone(log.id, now)
        UndoResult.Undone(log, applied = true)
    }

    /** مكدّس التراجع الحالي (آخر 20 داخل النافذة) لعرضه أو فحصه قبل التراجع. */
    suspend fun undoStack(): List<EditLogEntity> {
        val settings = getSettings()
        val since = clock() - settings.undoWindowSec * 1000L
        return editLogDao.undoableStack(since, limit = UNDO_STACK_SIZE)
    }

    /**
     * استرجاع حالة ما قبل عملية مسجلة بعينها، في أي وقت (خارج نافذة التراجع):
     * يعيد oldValue/oldIsAbsent نشطةً (deletedAt = null) حتى لو حُذف الصف
     * فيزيائيًا من السلة، ما دام الطالب موجودًا. يُسجَّل RESTORE جديد.
     * إن كانت الحالة السابقة «لا صف» فالنتيجة مسح ناعم للصف الحالي.
     */
    suspend fun restoreFromLog(logId: Long): WriteResult = db.withTransaction {
        val log = editLogDao.getById(logId)
            ?: throw IllegalArgumentException("سجل غير موجود: $logId")
        val studentId = log.studentId
            ?: return@withTransaction WriteResult.NoChange("السجل بلا طالب")
        if (log.opType == EditOp.AVERAGE_OVERRIDE) {
            // استرجاع قيمة الـoverride السابقة؛ WriteResult بلا درجة هنا
            // فالنتيجة NoChange وصفية رغم التطبيق، والسجل الجديد هو الدليل.
            val student = requireStudent(studentId)
            val currentOverride = averageOverrideDao.get(studentId)?.value
            if (currentOverride == log.oldValue) {
                return@withTransaction WriteResult.NoChange("المتوسط اليدوي كما كان")
            }
            applyAverageOverride(student, log.oldValue, clock())
            editLogDao.insert(
                EditLogEntity(
                    classId = student.classId,
                    studentId = studentId,
                    gradeId = null,
                    week = null,
                    opType = EditOp.RESTORE,
                    oldValue = currentOverride,
                    oldIsAbsent = null,
                    newValue = log.oldValue,
                    newIsAbsent = null,
                    timestamp = clock()
                )
            )
            return@withTransaction WriteResult.NoChange("استُرجع المتوسط اليدوي السابق")
        }
        val week = log.week
            ?: return@withTransaction WriteResult.NoChange("السجل بلا أسبوع")
        val student = requireStudent(studentId)
        val target = if (log.oldValue == null && log.oldIsAbsent == null) {
            GradeSnapshot.EMPTY
        } else {
            GradeSnapshot(
                value = log.oldValue, isAbsent = log.oldIsAbsent, deletedAt = null,
                assessmentScore = log.oldAssessmentScore,
                homeworkScore = log.oldHomeworkScore,
                attendanceScore = log.oldAttendanceScore,
                legacyTotalOnly = log.oldLegacyTotalOnly
            )
        }
        applySnapshot(
            student = student,
            week = week,
            target = target,
            forcedOp = EditOp.RESTORE,
            allowInactiveStudent = true
        )
    }

    fun observeEditLog(classId: Long, limit: Int = 100): Flow<List<EditLogEntity>> =
        editLogDao.observeRecent(classId, limit)

    // ------------------------------------------------------------------ سلة

    /**
     * الممسوح داخل مدة الاحتفاظ في الإعدادات. حدّ القطع يتحرك مع تغيّر
     * الإعدادات، وما تجاوز المدة يختفي من السلة فورًا ويُحذف فيزيائيًا
     * بالتنظيف اليومي. (الاستعلام يجلب كل الممسوح والترشيح هنا، لأن حدّ
     * القطع متغير مع الإعدادات وحجم السلة صغير بطبيعته.)
     */
    fun observeTrash(): Flow<List<TrashGradeRow>> =
        combine(settingsDao.observe(), gradeDao.observeTrash(0L)) { settings, rows ->
            val cutoff = trashCutoff(settings ?: SettingsEntity())
            rows.filter { (it.grade.deletedAt ?: 0L) >= cutoff }
        }

    /**
     * حذف فيزيائي للممسوح الأقدم من مدة الاحتفاظ فقط، ويرجع عدد المحذوف.
     * هذه الدالة وحدها (عبر TrashCleanupWorker يوميًا) تحذف صفوف درجات فعليًا.
     */
    suspend fun purgeExpiredTrash(): Int = db.withTransaction {
        val settings = settingsDao.get() ?: SettingsEntity()
        gradeDao.purgeDeletedBefore(trashCutoff(settings))
    }

    private fun trashCutoff(settings: SettingsEntity): Long =
        clock() - settings.trashRetentionDays * DAY_MS

    // ------------------------------------------------------------------ داخلي

    /**
     * لقطة حالة درجة كاملة: (مجموع، غياب، وقت مسح، الخانات الثلاث،
     * علامة المجموع القديم). الكل null = لا صف أصلًا. المساواة تشمل
     * الخانات، فتعديل خانة مع ثبات المجموع كتابة حقيقية تُسجَّل.
     */
    private data class GradeSnapshot(
        val value: Double?,
        val isAbsent: Boolean?,
        val deletedAt: Long?,
        val assessmentScore: Double? = null,
        val homeworkScore: Double? = null,
        val attendanceScore: Double? = null,
        val legacyTotalOnly: Boolean? = null
    ) {
        companion object {
            val EMPTY = GradeSnapshot(value = null, isAbsent = null, deletedAt = null)

            /** لقطة نشطة من خانات: المجموع مجموع الحاضر، بلا علامة قديم. */
            fun fromComponents(components: ComponentScores): GradeSnapshot =
                GradeSnapshot(
                    value = components.total,
                    isAbsent = false,
                    deletedAt = null,
                    assessmentScore = components.assessment,
                    homeworkScore = components.homework,
                    attendanceScore = components.attendance,
                    legacyTotalOnly = false
                )
        }
    }

    private fun GradeEntity.snapshot(): GradeSnapshot = GradeSnapshot(
        value = value,
        isAbsent = isAbsent,
        deletedAt = deletedAt,
        assessmentScore = assessmentScore,
        homeworkScore = homeworkScore,
        attendanceScore = attendanceScore,
        // قيمة بلا خانات مجموع قديم ولو غابت العلامة (صفوف واجهة قديمة)،
        // والغياب بلا علامة أصلًا (null) حتى تساوي لقطته هدف رصد الغياب.
        legacyTotalOnly = when {
            value == null -> null
            legacyTotalOnly || componentScores().isEmpty -> true
            else -> false
        }
    )

    private suspend fun writeGrade(
        studentId: Long,
        week: Int,
        target: GradeSnapshot
    ): WriteResult = db.withTransaction {
        requireWeek(week)
        val student = requireStudent(studentId)
        require(student.active) { "الطالب غير نشط، لا رصد جديد له" }
        val targetComponents = ComponentScores(
            assessment = target.assessmentScore,
            homework = target.homeworkScore,
            attendance = target.attendanceScore
        )
        if (!targetComponents.isEmpty) {
            // خانات: كل خانة ضد حدها، والمجموع المخزن مجموع الحاضر حتمًا.
            require(target.value == targetComponents.total) {
                "مجموع الأسبوع لا يساوي مجموع خاناته"
            }
            for (component in GradeComponent.entries) {
                val value = targetComponents[component] ?: continue
                when (val validation = validateComponent(value, component)) {
                    is GradeValidation.Valid -> Unit
                    is GradeValidation.Invalid -> throw IllegalArgumentException(
                        "درجة ${component.arabicName} مرفوضة: $value " +
                            "(${validation.reason}) وحدها ${component.maxScore}"
                    )
                }
            }
        } else {
            target.value?.let { value ->
                val clazz = requireClass(student.classId)
                when (val validation = validateGrade(value, clazz.maxScore)) {
                    is GradeValidation.Valid -> Unit
                    is GradeValidation.Invalid -> throw IllegalArgumentException(
                        "درجة مرفوضة: $value (${validation.reason}) والنهاية العظمى ${clazz.maxScore}"
                    )
                }
            }
        }
        applySnapshot(student = student, week = week, target = target, forcedOp = null)
    }

    /**
     * تطبيق حالة مستهدفة على صف طالب/أسبوع + كتابة edit_log، داخل transaction
     * المستدعي. نوع العملية يُستنتج إن لم يُفرض: لا صف ← CREATE، ممسوح إلى نشط
     * ← RESTORE، نشط إلى ممسوح ← DELETE، غير ذلك UPDATE.
     * [forceLog] يكتب سجلًا حتى عند عدم التغيير (لتوثيق التراجع).
     */
    private suspend fun applySnapshot(
        student: StudentEntity,
        week: Int,
        target: GradeSnapshot,
        forcedOp: String?,
        forceLog: Boolean = false,
        allowInactiveStudent: Boolean = false
    ): WriteResult {
        if (!allowInactiveStudent) {
            require(student.active) { "الطالب غير نشط" }
        }
        val now = clock()
        val existing = gradeDao.get(student.id, week)
        val oldSnapshot = existing?.snapshot() ?: GradeSnapshot.EMPTY

        if (oldSnapshot == target && !forceLog) {
            return WriteResult.NoChange("نفس الحالة الحالية")
        }

        if (existing == null && target == GradeSnapshot.EMPTY) {
            // لا صف والهدف «لا صف»: لا ننشئ صفًا فارغًا مخالفًا لثابت الكتابة.
            // يحدث عند تراجع/استرجاع بعد حذف فيزيائي نادر؛ نوثّق فقط إن طُلب.
            if (forceLog) {
                insertLog(student, week, gradeId = null, opType = forcedOp ?: EditOp.UNDO,
                    old = oldSnapshot, new = target, now = now)
            }
            return WriteResult.NoChange("لا صف أصلًا")
        }

        val newEntity: GradeEntity = when {
            existing == null -> GradeEntity(
                studentId = student.id,
                week = week,
                value = target.value,
                isAbsent = target.isAbsent ?: false,
                updatedAt = now,
                deletedAt = target.deletedAt,
                assessmentScore = target.assessmentScore,
                homeworkScore = target.homeworkScore,
                attendanceScore = target.attendanceScore,
                legacyTotalOnly = target.legacyTotalOnly ?: false
            )
            // الهدف «لا صف» (تراجع عن إنشاء): مسح ناعم يحتفظ بالقيمة للسلة.
            target == GradeSnapshot.EMPTY -> existing.copy(
                updatedAt = now,
                deletedAt = existing.deletedAt ?: now
            )
            else -> existing.copy(
                value = target.value,
                isAbsent = target.isAbsent ?: false,
                updatedAt = now,
                deletedAt = target.deletedAt,
                assessmentScore = target.assessmentScore,
                homeworkScore = target.homeworkScore,
                attendanceScore = target.attendanceScore,
                legacyTotalOnly = target.legacyTotalOnly ?: false
            )
        }

        val gradeId = gradeDao.upsert(newEntity)
        val saved = newEntity.copy(id = if (newEntity.id != 0L) newEntity.id else gradeId)
        val newSnapshot = saved.snapshot()

        val opType = forcedOp ?: when {
            existing == null -> EditOp.CREATE
            existing.deletedAt != null && saved.deletedAt == null -> EditOp.RESTORE
            existing.deletedAt == null && saved.deletedAt != null -> EditOp.DELETE
            else -> EditOp.UPDATE
        }

        val logId = insertLog(
            student, week, gradeId = saved.id, opType = opType,
            old = oldSnapshot, new = newSnapshot, now = now
        )
        return WriteResult.Applied(grade = saved, logId = logId, opType = opType)
    }

    private suspend fun insertLog(
        student: StudentEntity,
        week: Int,
        gradeId: Long?,
        opType: String,
        old: GradeSnapshot,
        new: GradeSnapshot,
        now: Long
    ): Long = editLogDao.insert(
        EditLogEntity(
            classId = student.classId,
            studentId = student.id,
            gradeId = gradeId,
            week = week,
            opType = opType,
            oldValue = old.value,
            oldIsAbsent = old.isAbsent,
            oldDeletedAt = old.deletedAt,
            newValue = new.value,
            newIsAbsent = new.isAbsent,
            newDeletedAt = new.deletedAt,
            oldAssessmentScore = old.assessmentScore,
            oldHomeworkScore = old.homeworkScore,
            oldAttendanceScore = old.attendanceScore,
            oldLegacyTotalOnly = old.legacyTotalOnly,
            newAssessmentScore = new.assessmentScore,
            newHomeworkScore = new.homeworkScore,
            newAttendanceScore = new.attendanceScore,
            newLegacyTotalOnly = new.legacyTotalOnly,
            timestamp = now,
            undoneAt = null
        )
    )

    private suspend fun requireClass(classId: Long): ClassEntity =
        classDao.getById(classId)
            ?: throw IllegalArgumentException("فصل غير موجود: $classId")

    private suspend fun requireStudent(studentId: Long): StudentEntity =
        studentDao.getById(studentId)
            ?: throw IllegalArgumentException("طالب غير موجود: $studentId")

    /**
     * التحقق من الأسبوع ضد قائمة الإعدادات الحالية لا الثابتة الافتراضية،
     * في كل كتابة (رصد/مسح/استرجاع) وضبط الأسبوع الحالي للفصل وقراءة درجة.
     * التراجع واسترجاع السجل بالمعرّف لا يمرّان من هنا عمدًا: استعادة حالة
     * سابقة يجب أن تعمل حتى لو حُذف أسبوعها من القائمة مؤقتًا.
     */
    private suspend fun requireWeek(week: Int) {
        val weeks = allowedWeeks()
        require(week in weeks) {
            "أسبوع غير مسموح: $week (المسموح حاليًا: $weeks)"
        }
    }

    /** تقسيم سطر CSV واحد مع دعم الحقول المقتبسة و"" كعلامة تنصيص حرفية. */
    private fun parseCsvLine(line: String, delimiter: Char): List<String> {
        val fields = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                    current.append('"')
                    i += 2
                }
                c == '"' -> {
                    inQuotes = !inQuotes
                    i++
                }
                !inQuotes && c == delimiter -> {
                    fields += current.toString()
                    current.clear()
                    i++
                }
                else -> {
                    current.append(c)
                    i++
                }
            }
        }
        fields += current.toString()
        return fields
    }

    companion object {
        /** حجم مكدّس التراجع الأقصى داخل النافذة. */
        const val UNDO_STACK_SIZE: Int = 20

        private const val DAY_MS: Long = 24L * 60 * 60 * 1000

        /** أسماء سطر العنوان المتوقعة بعد التطبيع. */
        private val CSV_HEADER_NAMES = setOf("name", "الاسم", "اسم الطالب", "student")
    }
}
