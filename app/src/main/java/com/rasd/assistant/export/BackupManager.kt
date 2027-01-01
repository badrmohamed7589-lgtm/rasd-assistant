package com.rasd.assistant.export

import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.WeeksConfig
import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.validateGrade
import com.rasd.assistant.domain.GradeValidation
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** طريقة الاستيراد التي يختارها المستخدم بعد المعاينة. */
enum class BackupImportMode {
    /** دمج: الأحدث يفوز على مستوى الفصل والطالب ودرجة كل أسبوع. */
    MERGE,

    /** استبدال كامل: بيانات النسخة تحل محل الحالية. */
    REPLACE
}

/**
 * منطق النسخ الاحتياطي النقي: بصمة SHA256، ضغط GZIP، تحقق، معاينة، ودمج.
 * لا يعتمد على أندرويد ولا org.json، فيُختبر بوحدة JVM عادية.
 * تحويل JSON نفسه في [BackupManager] لأن org.json مدمج في أندرويد فقط.
 */
object BackupCore {

    /**
     * إصدار 2: خانات الأسبوع الثلاث في كل درجة. إصدار 1 (مجموع فقط)
     * يبقى مدعومًا للاستعادة: درجاته مجموع قديم بلا خانات كما هي.
     */
    const val CURRENT_SCHEMA_VERSION: Int = 2
    const val MIN_SUPPORTED_SCHEMA_VERSION: Int = 1

    /** سقف حجم فك الضغط حماية من ملف تالف/مفخخ يستهلك الذاكرة. */
    const val MAX_DECOMPRESSED_BYTES: Int = 64 * 1024 * 1024

    /**
     * مفتاح قائمة الأسابيع المسموحة داخل [BackupData.settings]، وقيمته
     * CSV كما في الإعدادات (مثل "2,3,4"). على طبقة البيانات/الواجهة وضع
     * القائمة الحالية بهذا المفتاح عند التصدير وقراءتها به عند الاستيراد؛
     * التحقق من صلاحيتها هنا في [validate] عند وجودها.
     */
    const val SETTING_ALLOWED_WEEKS: String = "allowedWeeks"

    /**
     * قائمة الأسابيع المحفوظة في إعدادات النسخة، أو null إن غابت
     * (نسخة أقدم من تعديل الأسابيع: تُبقى قائمة الجهاز الحالية).
     * قيمة حاضرة فاسدة ترمي [BackupException] بدل تطبيق قائمة مشوّهة.
     */
    fun allowedWeeksSetting(settings: Map<String, String>): List<Int>? {
        val csv = settings[SETTING_ALLOWED_WEEKS] ?: return null
        val weeks = csv.split(",").map { part ->
            part.trim().toIntOrNull()
                ?: throw BackupException(
                    "النسخة الاحتياطية تالفة: قائمة أسابيع غير صالحة «$csv»."
                )
        }
        return try {
            WeeksConfig(weeks).weeks
        } catch (e: IllegalArgumentException) {
            throw BackupException(
                "النسخة الاحتياطية تالفة: قائمة أسابيع غير صالحة «$csv»."
            )
        }
    }

    /**
     * مفتاح المقسوم عليه اليدوي في [BackupData.settings]: قيمة عددية
     * موجبة، أو فارغة = تلقائي (يتبع عدد الأسابيع)، وغياب المفتاح =
     * غير محدد في نسخة أقدم (تُبقى قيمة الجهاز عند الاستيراد؛ يميّز
     * المستدعي بـsettings.containsKey). عند التصدير يُكتب دائمًا،
     * فارغًا عند التلقائي، حتى لا يضيع الرجوع للتلقائي عند الاستيراد.
     */
    const val SETTING_DIVISOR_OVERRIDE: String = "divisorOverride"

    /** مفتاح طريقة تقريب المتوسط في الإعدادات: EXACT/HALF/INTEGER. */
    const val SETTING_AVERAGE_ROUNDING: String = "averageRounding"

    /**
     * المقسوم عليه اليدوي المحفوظ: null عند التلقائي أو غياب المفتاح،
     * وقيمة فاسدة (غير عددية أو غير موجبة) ترمي [BackupException].
     */
    fun divisorOverrideSetting(settings: Map<String, String>): Int? {
        val raw = settings[SETTING_DIVISOR_OVERRIDE]?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val divisor = raw.toIntOrNull()
        if (divisor == null || divisor <= 0) {
            throw BackupException(
                "النسخة الاحتياطية تالفة: مقسوم عليه غير صالح «$raw»."
            )
        }
        return divisor
    }

    /**
     * طريقة التقريب المحفوظة، أو null إن غابت (نسخة أقدم).
     * قيمة حاضرة غير معروفة ترمي [BackupException].
     */
    fun averageRoundingSetting(settings: Map<String, String>): AverageRounding? {
        val raw = settings[SETTING_AVERAGE_ROUNDING] ?: return null
        return AverageRounding.entries.firstOrNull { it.name == raw }
            ?: throw BackupException(
                "النسخة الاحتياطية تالفة: طريقة تقريب غير معروفة «$raw»."
            )
    }

    fun isSupportedSchema(version: Int): Boolean =
        version in MIN_SUPPORTED_SCHEMA_VERSION..CURRENT_SCHEMA_VERSION

    /** بصمة SHA256 سداسية صغيرة الحروف. */
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun verifyChecksum(payload: ByteArray, expectedHex: String): Boolean =
        sha256Hex(payload).equals(expectedHex.trim(), ignoreCase = true)

    fun gzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }

    /** فك ضغط مع سقف حجم؛ أي تلف يُرفض برسالة عربية لا باستثناء خام. */
    fun gunzip(bytes: ByteArray, maxBytes: Int = MAX_DECOMPRESSED_BYTES): ByteArray {
        try {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        throw BackupException("ملف النسخة الاحتياطية كبير جدًا أو تالف، ولم يتم استيراد أي شيء.")
                    }
                    out.write(buffer, 0, read)
                }
                return out.toByteArray()
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("ملف النسخة الاحتياطية تالف أو ليس نسخة صالحة، ولم يتم استيراد أي شيء.")
        }
    }

    fun isGzip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()

    /**
     * تحقق بنيوي كامل قبل التصدير وبعد الاستيراد: أسبوع أي درجة داخل
     * 1..52 فقط (درجة أسبوع غير مسموح حاليًا محفوظة وتُصدَّر وتُستورد
     * كما هي، لا تُسقط)، درجات داخل النهاية العظمى وبخطوة نصف،
     * ومعرّفات غير مكررة، وقائمة أسابيع الإعدادات صالحة إن وُجدت.
     */
    fun validate(data: BackupData) {
        if (!isSupportedSchema(data.schemaVersion)) {
            throw BackupException(
                "إصدار النسخة الاحتياطية (${data.schemaVersion}) غير مدعوم في هذا الإصدار من التطبيق."
            )
        }
        val classIds = mutableSetOf<String>()
        for (cls in data.classes) {
            if (cls.id.isBlank() || !classIds.add(cls.id)) {
                throw BackupException("النسخة الاحتياطية تالفة: معرّف فصل مكرر أو فارغ.")
            }
            if (cls.maxScore <= 0.0 || cls.maxScore.isNaN() || cls.maxScore.isInfinite()) {
                throw BackupException("النسخة الاحتياطية تالفة: نهاية عظمى غير صالحة لفصل «${cls.name}».")
            }
            val studentIds = mutableSetOf<String>()
            for (student in cls.students) {
                if (student.id.isBlank() || !studentIds.add(student.id)) {
                    throw BackupException("النسخة الاحتياطية تالفة: معرّف طالب مكرر أو فارغ في فصل «${cls.name}».")
                }
                if (student.name.isBlank()) {
                    throw BackupException("النسخة الاحتياطية تالفة: طالب بلا اسم في فصل «${cls.name}».")
                }
                if (student.seatNumber != null && student.seatNumber <= 0) {
                    throw BackupException("النسخة الاحتياطية تالفة: رقم جلوس غير صالح للطالب «${student.name}».")
                }
                val override = student.averageOverride
                if (override != null && (!override.isFinite() || override < 0.0)) {
                    throw BackupException(
                        "النسخة الاحتياطية تالفة: متوسط يدوي غير صالح للطالب «${student.name}»."
                    )
                }
                val weeks = mutableSetOf<Int>()
                for (grade in student.grades) {
                    if (grade.week !in 1..52 || !weeks.add(grade.week)) {
                        throw BackupException(
                            "النسخة الاحتياطية تالفة: أسبوع خارج 1..52 أو مكرر (${grade.week}) للطالب «${student.name}»."
                        )
                    }
                    if (grade.state is GradeState.Recorded &&
                        validateGrade(grade.state.value, cls.maxScore) !is GradeValidation.Valid
                    ) {
                        throw BackupException(
                            "النسخة الاحتياطية تالفة: درجة غير صالحة (${grade.state.value}) للطالب «${student.name}»."
                        )
                    }
                    // الخانات نفسها مضمونة الحدود/الخطوة عند بناء
                    // ComponentScores؛ هنا اتساقها مع الحالة والمجموع.
                    val components = grade.components
                    if (components != null) {
                        val consistent = !components.isEmpty &&
                            !grade.legacyTotalOnly &&
                            when (val state = grade.state) {
                                is GradeState.Recorded ->
                                    kotlin.math.abs(state.value - components.total) < 1e-9
                                GradeState.Deleted -> true
                                GradeState.Absent, GradeState.Unrecorded -> false
                            }
                        if (!consistent) {
                            throw BackupException(
                                "النسخة الاحتياطية تالفة: خانات أسبوع ${grade.week} " +
                                    "لا تطابق مجموعها/حالتها للطالب «${student.name}»."
                            )
                        }
                    }
                    if (grade.legacyTotalOnly &&
                        grade.state != GradeState.Deleted &&
                        grade.state !is GradeState.Recorded
                    ) {
                        throw BackupException(
                            "النسخة الاحتياطية تالفة: علامة مجموع قديم بلا مجموع " +
                                "في أسبوع ${grade.week} للطالب «${student.name}»."
                        )
                    }
                }
            }
        }
        // ترمي إن وُجدت قيم إعدادات فاسدة (أسابيع/مقسوم عليه/تقريب)
        allowedWeeksSetting(data.settings)
        divisorOverrideSetting(data.settings)
        averageRoundingSetting(data.settings)
        val logIds = mutableSetOf<String>()
        for (log in data.editLogs) {
            if (log.id.isBlank() || !logIds.add(log.id)) {
                throw BackupException("النسخة الاحتياطية تالفة: معرّف سطر سجل تعديلات مكرر أو فارغ.")
            }
        }
    }

    /** ملخص المعاينة، مع عدّ الفصول المتعارضة مع البيانات الحالية إن وُجدت. */
    fun preview(incoming: BackupData, current: BackupData? = null): BackupPreview {
        validate(incoming)
        val currentIds = current?.classes?.map { it.id }?.toSet() ?: emptySet()
        return BackupPreview(
            schemaVersion = incoming.schemaVersion,
            exportedAtMillis = incoming.exportedAtMillis,
            classNames = incoming.classes.map { it.name },
            studentCount = incoming.classes.sumOf { it.students.size },
            gradeCount = incoming.classes.sumOf { cls -> cls.students.sumOf { it.grades.size } },
            editLogCount = incoming.editLogs.size,
            conflictingClassCount = incoming.classes.count { it.id in currentIds }
        )
    }

    /** تطبيق الاستيراد على البيانات الحالية وإرجاع النتيجة لحفظها ذريًا. */
    fun applyImport(current: BackupData, incoming: BackupData, mode: BackupImportMode): BackupData {
        validate(incoming)
        return when (mode) {
            BackupImportMode.REPLACE -> incoming
            BackupImportMode.MERGE -> merge(current, incoming)
        }
    }

    /**
     * دمج «الأحدث يفوز»: بيانات الفصل والطالب من النسخة الأحدث زمنيًا،
     * ودرجة كل أسبوع على حدة من الأحدث، وسجل التعديلات اتحاد بالمعرّف،
     * والإعدادات كتلة واحدة من الأحدث. التعادل الزمني يُبقي الحالي.
     */
    fun merge(current: BackupData, incoming: BackupData): BackupData {
        validate(current)
        validate(incoming)
        val incomingById = incoming.classes.associateBy { it.id }
        val mergedClasses = mutableListOf<BackupClass>()
        for (cls in current.classes) {
            val other = incomingById[cls.id]
            mergedClasses += if (other == null) cls else mergeClass(cls, other)
        }
        val currentIds = current.classes.map { it.id }.toSet()
        mergedClasses += incoming.classes.filter { it.id !in currentIds }

        val logsById = linkedMapOf<String, EditLogExportData>()
        for (log in current.editLogs) logsById[log.id] = log
        for (log in incoming.editLogs) {
            val existing = logsById[log.id]
            if (existing == null || log.timestampMillis > existing.timestampMillis) {
                logsById[log.id] = log
            }
        }

        val settingsFromIncoming =
            incoming.settingsUpdatedAtMillis > current.settingsUpdatedAtMillis
        val result = BackupData(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            exportedAtMillis = maxOf(current.exportedAtMillis, incoming.exportedAtMillis),
            classes = mergedClasses,
            editLogs = logsById.values.sortedWith(
                compareBy<EditLogExportData> { it.timestampMillis }.thenBy { it.id }
            ),
            settings = if (settingsFromIncoming) incoming.settings else current.settings,
            settingsUpdatedAtMillis = maxOf(
                current.settingsUpdatedAtMillis, incoming.settingsUpdatedAtMillis
            )
        )
        validate(result)
        return result
    }

    private fun mergeClass(current: BackupClass, incoming: BackupClass): BackupClass {
        val meta = if (incoming.updatedAtMillis > current.updatedAtMillis) incoming else current
        val incomingById = incoming.students.associateBy { it.id }
        val students = mutableListOf<BackupStudent>()
        for (student in current.students) {
            val other = incomingById[student.id]
            students += if (other == null) student else mergeStudent(student, other)
        }
        val currentIds = current.students.map { it.id }.toSet()
        students += incoming.students.filter { it.id !in currentIds }
        return BackupClass(
            id = current.id,
            name = meta.name,
            maxScore = meta.maxScore,
            updatedAtMillis = maxOf(current.updatedAtMillis, incoming.updatedAtMillis),
            students = students
        )
    }

    private fun mergeStudent(current: BackupStudent, incoming: BackupStudent): BackupStudent {
        val meta = if (incoming.updatedAtMillis > current.updatedAtMillis) incoming else current
        val gradesByWeek = linkedMapOf<Int, BackupGrade>()
        for (grade in current.grades) gradesByWeek[grade.week] = grade
        for (grade in incoming.grades) {
            val existing = gradesByWeek[grade.week]
            if (existing == null || grade.updatedAtMillis > existing.updatedAtMillis) {
                gradesByWeek[grade.week] = grade
            }
        }
        // الـoverride اليدوي الأحدث يفوز بوقته الخاص، بما فيه إلغاؤه
        // (قيمة null بوقت أحدث). التعادل يُبقي الحالي.
        val overrideFromIncoming =
            incoming.averageOverrideUpdatedAtMillis > current.averageOverrideUpdatedAtMillis
        return BackupStudent(
            id = current.id,
            name = meta.name,
            seatNumber = meta.seatNumber,
            aliases = meta.aliases,
            updatedAtMillis = maxOf(current.updatedAtMillis, incoming.updatedAtMillis),
            // كل الأسابيع المحفوظة تبقى مرتبة، بما فيها غير المسموح حاليًا
            grades = gradesByWeek.values.sortedBy { it.week },
            averageOverride = if (overrideFromIncoming) incoming.averageOverride
                else current.averageOverride,
            averageOverrideUpdatedAtMillis = maxOf(
                current.averageOverrideUpdatedAtMillis,
                incoming.averageOverrideUpdatedAtMillis
            )
        )
    }
}

/**
 * تصدير/استيراد النسخة الاحتياطية كملف: GZIP حول JSON غلاف يحتوي
 * schemaVersion وchecksum SHA256 ونص الحمولة JSON كما هو (نصًا، حتى
 * لا يتغير ترتيب المفاتيح عند إعادة التسلسل فيفسد التحقق من البصمة).
 * يستخدم org.json المدمج في أندرويد فقط، بلا أي مكتبة خارجية.
 *
 * هذه الطبقة لا تلمس Room: ترجع [BackupData] وعلى طبقة البيانات حفظها
 * في معاملة واحدة (transaction) حتى لا يبقى استيراد نصف منفّذ.
 */
object BackupManager {

    const val FILE_EXTENSION: String = "rasdbackup"
    const val MIME_TYPE: String = "application/gzip"

    /** إصدار مخطط النسخة الحالي، كما يعرّفه [BackupCore]. */
    const val CURRENT_SCHEMA_VERSION: Int = BackupCore.CURRENT_SCHEMA_VERSION

    /** تصدير نسخة كاملة إلى بايتات جاهزة للمشاركة أو الحفظ عبر SAF. */
    fun exportBackup(data: BackupData): ByteArray {
        BackupCore.validate(data)
        val payloadJson = payloadToJson(data).toString()
        val envelope = JSONObject()
            .put("schemaVersion", data.schemaVersion)
            .put("exportedAtMillis", data.exportedAtMillis)
            .put("checksum", BackupCore.sha256Hex(payloadJson.toByteArray(Charsets.UTF_8)))
            .put("payload", payloadJson)
        return BackupCore.gzip(envelope.toString().toByteArray(Charsets.UTF_8))
    }

    /**
     * قراءة نسخة والتحقق منها كاملة (ضغط، إصدار، بصمة، بنية).
     * أي فشل يرمي [BackupException] برسالة عربية، ولا يُرجع بيانات جزئية.
     * يُقبل أيضًا JSON غير مضغوط بنفس شكل الغلاف، تيسيرًا للاسترجاع اليدوي.
     */
    fun parseBackup(bytes: ByteArray): BackupData {
        if (bytes.isEmpty()) {
            throw BackupException("ملف النسخة الاحتياطية فارغ، ولم يتم استيراد أي شيء.")
        }
        val envelopeText = if (BackupCore.isGzip(bytes)) {
            String(BackupCore.gunzip(bytes), Charsets.UTF_8)
        } else {
            String(bytes, Charsets.UTF_8)
        }
        val envelope = try {
            JSONObject(envelopeText)
        } catch (e: JSONException) {
            throw BackupException("ملف النسخة الاحتياطية تالف أو ليس نسخة صالحة، ولم يتم استيراد أي شيء.")
        }
        val schema = envelope.optInt("schemaVersion", -1)
        if (!BackupCore.isSupportedSchema(schema)) {
            throw BackupException(
                "إصدار النسخة الاحتياطية ($schema) غير مدعوم في هذا الإصدار من التطبيق، ولم يتم استيراد أي شيء."
            )
        }
        val payloadJson = envelope.optString("payload", "")
        val checksum = envelope.optString("checksum", "")
        if (payloadJson.isEmpty() || checksum.isEmpty() ||
            !BackupCore.verifyChecksum(payloadJson.toByteArray(Charsets.UTF_8), checksum)
        ) {
            throw BackupException("بصمة النسخة الاحتياطية لا تطابق محتواها؛ الملف تالف أو معدّل، ولم يتم استيراد أي شيء.")
        }
        val data = try {
            payloadFromJson(JSONObject(payloadJson))
        } catch (e: BackupException) {
            throw e
        } catch (e: JSONException) {
            throw BackupException("محتوى النسخة الاحتياطية تالف، ولم يتم استيراد أي شيء.")
        }
        if (data.schemaVersion != schema) {
            throw BackupException("النسخة الاحتياطية تالفة: اختلاف إصدار الغلاف عن المحتوى.")
        }
        BackupCore.validate(data)
        return data
    }

    /** معاينة قبل الاستيراد: قراءة وتحقق كاملان بلا أي كتابة. */
    fun previewBackup(bytes: ByteArray, current: BackupData? = null): BackupPreview =
        BackupCore.preview(parseBackup(bytes), current)

    /** استيراد بدمج أو استبدال؛ النتيجة تُحفظ من طبقة البيانات ذريًا. */
    fun importBackup(bytes: ByteArray, current: BackupData, mode: BackupImportMode): BackupData =
        BackupCore.applyImport(current, parseBackup(bytes), mode)

    // ---- تسلسل الحمولة JSON ----

    private fun payloadToJson(data: BackupData): JSONObject {
        val root = JSONObject()
            .put("schemaVersion", data.schemaVersion)
            .put("exportedAtMillis", data.exportedAtMillis)
            .put("settingsUpdatedAtMillis", data.settingsUpdatedAtMillis)
        val settings = JSONObject()
        for ((key, value) in data.settings) settings.put(key, value)
        root.put("settings", settings)

        val classes = JSONArray()
        for (cls in data.classes) {
            val students = JSONArray()
            for (student in cls.students) {
                val grades = JSONArray()
                for (grade in student.grades) grades.put(gradeToJson(grade))
                val obj = JSONObject()
                    .put("id", student.id)
                    .put("name", student.name)
                    .put("aliases", JSONArray(student.aliases))
                    .put("updatedAtMillis", student.updatedAtMillis)
                    .put("grades", grades)
                if (student.seatNumber != null) obj.put("seatNumber", student.seatNumber)
                if (student.averageOverride != null) {
                    obj.put("averageOverride", student.averageOverride)
                }
                if (student.averageOverrideUpdatedAtMillis > 0L) {
                    obj.put(
                        "averageOverrideUpdatedAtMillis",
                        student.averageOverrideUpdatedAtMillis
                    )
                }
                students.put(obj)
            }
            classes.put(
                JSONObject()
                    .put("id", cls.id)
                    .put("name", cls.name)
                    .put("maxScore", cls.maxScore)
                    .put("updatedAtMillis", cls.updatedAtMillis)
                    .put("students", students)
            )
        }
        root.put("classes", classes)

        val logs = JSONArray()
        for (log in data.editLogs) {
            val obj = JSONObject()
                .put("id", log.id)
                .put("timestampMillis", log.timestampMillis)
                .put("action", log.action)
                .put("className", log.className)
                .put("studentName", log.studentName)
                .put("oldValue", log.oldValue)
                .put("newValue", log.newValue)
                .put("component", log.component)
                .put("source", log.source)
            if (log.week != null) obj.put("week", log.week)
            logs.put(obj)
        }
        root.put("editLogs", logs)
        return root
    }

    private fun gradeToJson(grade: BackupGrade): JSONObject {
        val obj = JSONObject()
            .put("week", grade.week)
            .put("updatedAtMillis", grade.updatedAtMillis)
        when (val state = grade.state) {
            is GradeState.Recorded -> obj.put("kind", "recorded").put("value", state.value)
            GradeState.Absent -> obj.put("kind", "absent")
            GradeState.Unrecorded -> obj.put("kind", "unrecorded")
            GradeState.Deleted -> obj.put("kind", "deleted")
        }
        val components = grade.components
        if (components != null) {
            components.assessment?.let { obj.put("assessment", it) }
            components.homework?.let { obj.put("homework", it) }
            components.attendance?.let { obj.put("attendance", it) }
        } else if (grade.legacyTotalOnly || grade.state is GradeState.Recorded) {
            // مجموع بلا خانات يُعلَّم صراحة في النسخ الجديدة، حتى لا
            // يُقرأ عند الاستعادة كخانات ناقصة تحتاج توزيعًا.
            obj.put("legacyTotalOnly", true)
        }
        return obj
    }

    private fun payloadFromJson(root: JSONObject): BackupData {
        val settings = mutableMapOf<String, String>()
        val settingsObj = root.optJSONObject("settings")
        if (settingsObj != null) {
            val keys = settingsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                settings[key] = settingsObj.optString(key, "")
            }
        }

        val classes = mutableListOf<BackupClass>()
        val classesArr = root.getJSONArray("classes")
        for (i in 0 until classesArr.length()) {
            val cls = classesArr.getJSONObject(i)
            val students = mutableListOf<BackupStudent>()
            val studentsArr = cls.optJSONArray("students") ?: JSONArray()
            for (j in 0 until studentsArr.length()) {
                val student = studentsArr.getJSONObject(j)
                val aliases = mutableListOf<String>()
                val aliasesArr = student.optJSONArray("aliases")
                if (aliasesArr != null) {
                    for (k in 0 until aliasesArr.length()) aliases += aliasesArr.optString(k, "")
                }
                val grades = mutableListOf<BackupGrade>()
                val gradesArr = student.optJSONArray("grades") ?: JSONArray()
                for (k in 0 until gradesArr.length()) {
                    grades += gradeFromJson(gradesArr.getJSONObject(k))
                }
                students += BackupStudent(
                    id = student.getString("id"),
                    name = student.getString("name"),
                    seatNumber = if (student.has("seatNumber") && !student.isNull("seatNumber"))
                        student.getInt("seatNumber") else null,
                    aliases = aliases,
                    updatedAtMillis = student.optLong("updatedAtMillis", 0L),
                    grades = grades,
                    averageOverride = if (student.has("averageOverride") &&
                        !student.isNull("averageOverride")
                    ) student.getDouble("averageOverride") else null,
                    averageOverrideUpdatedAtMillis =
                        student.optLong("averageOverrideUpdatedAtMillis", 0L)
                )
            }
            classes += BackupClass(
                id = cls.getString("id"),
                name = cls.optString("name", ""),
                maxScore = cls.getDouble("maxScore"),
                updatedAtMillis = cls.optLong("updatedAtMillis", 0L),
                students = students
            )
        }

        val logs = mutableListOf<EditLogExportData>()
        val logsArr = root.optJSONArray("editLogs") ?: JSONArray()
        for (i in 0 until logsArr.length()) {
            val log = logsArr.getJSONObject(i)
            logs += EditLogExportData(
                id = log.getString("id"),
                timestampMillis = log.optLong("timestampMillis", 0L),
                action = log.optString("action", ""),
                className = log.optString("className", ""),
                studentName = log.optString("studentName", ""),
                week = if (log.has("week") && !log.isNull("week")) log.getInt("week") else null,
                oldValue = log.optString("oldValue", ""),
                newValue = log.optString("newValue", ""),
                component = log.optString("component", ""),
                source = log.optString("source", "")
            )
        }

        return BackupData(
            schemaVersion = root.getInt("schemaVersion"),
            exportedAtMillis = root.optLong("exportedAtMillis", 0L),
            classes = classes,
            editLogs = logs,
            settings = settings,
            settingsUpdatedAtMillis = root.optLong("settingsUpdatedAtMillis", 0L)
        )
    }

    private fun gradeFromJson(obj: JSONObject): BackupGrade {
        val state: GradeState = when (val kind = obj.getString("kind")) {
            "recorded" -> GradeState.Recorded(obj.getDouble("value"))
            "absent" -> GradeState.Absent
            "unrecorded" -> GradeState.Unrecorded
            "deleted" -> GradeState.Deleted
            else -> throw BackupException("النسخة الاحتياطية تالفة: حالة درجة غير معروفة «$kind».")
        }
        fun componentValue(key: String): Double? =
            if (obj.has(key) && !obj.isNull(key)) obj.getDouble(key) else null
        val assessment = componentValue("assessment")
        val homework = componentValue("homework")
        val attendance = componentValue("attendance")
        val components = if (assessment == null && homework == null && attendance == null) {
            null
        } else {
            try {
                ComponentScores(
                    assessment = assessment,
                    homework = homework,
                    attendance = attendance
                )
            } catch (e: IllegalArgumentException) {
                throw BackupException(
                    "النسخة الاحتياطية تالفة: خانة خارج حدها أو خطوتها (${e.message})."
                )
            }
        }
        return BackupGrade(
            week = obj.getInt("week"),
            state = state,
            updatedAtMillis = obj.optLong("updatedAtMillis", 0L),
            components = components,
            // نسخة قديمة (مخطط 1) بلا حقول خانات: مرصودها مجموع قديم.
            legacyTotalOnly = obj.optBoolean("legacyTotalOnly", false) ||
                (components == null && state is GradeState.Recorded)
        )
    }
}
