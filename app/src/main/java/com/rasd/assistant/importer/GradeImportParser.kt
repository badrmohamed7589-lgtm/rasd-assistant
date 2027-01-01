package com.rasd.assistant.importer

import com.rasd.assistant.domain.ArabicText
import com.rasd.assistant.domain.Student
import com.rasd.assistant.domain.formatGrade
import java.util.Locale
import kotlin.math.abs

/**
 * واجهة استيراد الأسماء والدرجات من Excel/CSV أوفلاين.
 *
 * الاستخدام من الواجهة لاحقًا:
 * ```
 * val preview = GradeImportParser.parse(
 *     bytes = fileBytes,
 *     fileName = displayName,
 *     existingStudents = classStudents,
 *     options = ImportOptions(defaultWeek = chosenWeek)
 * )
 * // عرض preview.rows وأخطائها، ولا حفظ إلا بعد تأكيد المستخدم
 * ```
 *
 * لا حفظ تلقائي ولا لمس لقاعدة البيانات ولا شبكة. الملف التالف أو
 * غير المدعوم لا يرمي استثناءً؛ يعود في [ImportPreview.fileIssues]
 * برسالة عربية وصفوف فارغة.
 *
 * كشف الأعمدة من عناوين عربية/إنجليزية شائعة، ومنها شكل سجل الرصد:
 * صف عنوان «الأسبوع الأول» فوق خانات تقييم20/واجب10/مواظبة10/مجموع40،
 * وشكل التصدير الأفقي «م | الاسم | أسبوع 1... | المجموع | المتوسط»
 * حيث مجموع الكل والمتوسط يُتجاهلان. المطابقة بالموجودين تامة أو
 * مطبّعة فقط، والغامض يُعلَّم للمراجعة بلا تخمين.
 */
object GradeImportParser {

    private const val HEADER_SCAN_ROWS = 12

    fun parse(
        bytes: ByteArray,
        fileName: String? = null,
        existingStudents: List<Student> = emptyList(),
        options: ImportOptions = ImportOptions()
    ): ImportPreview {
        if (bytes.isEmpty()) {
            return failedPreview(
                format = null, fileName = fileName,
                code = ImportIssueCode.EMPTY_FILE,
                messageAr = "الملف فارغ؛ اختر ملف Excel أو CSV فيه كشف الطلاب."
            )
        }
        val format = detectFormat(bytes, fileName)
            ?: return failedPreview(
                format = null, fileName = fileName,
                code = ImportIssueCode.UNSUPPORTED_FORMAT,
                messageAr = unsupportedMessage(fileName)
            )
        val table = try {
            when (format) {
                ImportSourceFormat.CSV -> CsvTableReader.read(bytes, options)
                ImportSourceFormat.XLSX -> XlsxTableReader.read(bytes, options)
            }
        } catch (e: ImportReadException) {
            return failedPreview(format, fileName, e.code, e.messageAr)
        }
        return buildPreview(format, fileName, table, existingStudents, options)
    }

    // ---------- كشف الصيغة ----------

    private fun detectFormat(bytes: ByteArray, fileName: String?): ImportSourceFormat? {
        // بصمة ZIP: XLSX حزمة ZIP دائمًا، وتغلب الامتداد.
        if (bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            (bytes[2] == 3.toByte() || bytes[2] == 5.toByte() || bytes[2] == 7.toByte())
        ) {
            return ImportSourceFormat.XLSX
        }
        // بصمة OLE: XLS القديم أو مستندات Office القديمة.
        if (bytes.size >= 4 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()
        ) {
            return null
        }
        val extension = fileName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) ?: ""
        return when (extension) {
            "xlsx", "xlsm" -> null // امتداد Excel بلا بصمة ZIP = تالف/غير مدعوم
            "xls", "ods", "pdf", "doc", "docx", "png", "jpg", "jpeg" -> null
            "csv", "tsv", "txt", "" -> if (looksLikeText(bytes)) ImportSourceFormat.CSV else null
            else -> if (looksLikeText(bytes)) ImportSourceFormat.CSV else null
        }
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        // UTF-16 فيه بايتات صفرية شرعية.
        if (bytes.size >= 2 &&
            ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) ||
                (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
        ) {
            return true
        }
        return bytes.take(8192).none { it == 0.toByte() }
    }

    private fun unsupportedMessage(fileName: String?): String {
        val extension = fileName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) ?: ""
        return when (extension) {
            "xls" -> "صيغة XLS القديمة غير مدعومة؛ افتح الملف في Excel واحفظه " +
                "بصيغة XLSX أو CSV ثم أعد الاستيراد."
            "xlsx", "xlsm" -> "الملف بامتداد Excel لكنه ليس XLSX صالحًا؛ " +
                "أعد حفظه من Excel بصيغة XLSX أو CSV."
            else -> "صيغة الملف غير مدعومة؛ المدعوم XLSX وCSV فقط."
        }
    }

    private fun failedPreview(
        format: ImportSourceFormat?,
        fileName: String?,
        code: ImportIssueCode,
        messageAr: String
    ): ImportPreview = ImportPreview(
        format = format,
        fileName = fileName,
        sheetName = null,
        sheetNames = emptyList(),
        delimiter = null,
        encodingName = null,
        headerRowNumber = null,
        columns = emptyList(),
        rows = emptyList(),
        fileIssues = listOf(ImportIssue(code, ImportIssueSeverity.ERROR, messageAr)),
        skippedRowCount = 0
    )

    // ---------- بناء المعاينة ----------

    private fun buildPreview(
        format: ImportSourceFormat,
        fileName: String?,
        table: RawTable,
        existingStudents: List<Student>,
        options: ImportOptions
    ): ImportPreview {
        val fileIssues = table.warnings.toMutableList()
        val nonBlankRows = table.rows.filter { !it.isBlank }
        if (nonBlankRows.isEmpty()) {
            fileIssues += ImportIssue(
                ImportIssueCode.EMPTY_FILE, ImportIssueSeverity.ERROR,
                "الملف لا يحتوي أي صفوف؛ تأكد من الورقة أو الملف المختار."
            )
            return preview(format, fileName, table, null, emptyList(), emptyList(), fileIssues, 0)
        }

        val header = detectHeader(table.rows, options)
        val columns: List<DetectedColumn>
        val dataRows: List<RawRow>
        val headerRowNumber: Int?
        if (header != null) {
            columns = header.columns
            headerRowNumber = table.rows[header.topIndex].number
            dataRows = table.rows.drop(header.dataStartIndex)
            fileIssues += header.warnings
            // ضمان: كل عمود متجاهل بعنوان له تحذير صريح، حتى لو
            // جاء التجاهل من مسار تصنيف لم يضف تحذيرًا.
            val warnedColumns = header.warnings
                .filter { it.code == ImportIssueCode.COLUMN_IGNORED }
                .mapNotNull { it.columnIndex }.toSet()
            val warnedHeaders = header.warnings
                .filter { it.code == ImportIssueCode.COLUMN_IGNORED }
                .map { it.messageAr }
            for (col in columns) {
                if (col.kind == ImportColumnKind.IGNORED &&
                    col.header.isNotBlank() &&
                    col.index !in warnedColumns &&
                    warnedHeaders.none { it.contains(col.header) }
                ) {
                    fileIssues += ImportIssue(
                        ImportIssueCode.COLUMN_IGNORED,
                        ImportIssueSeverity.WARNING,
                        "عمود «${col.header}» تُرك دون استيراد.",
                        columnIndex = col.index, rawValue = col.header
                    )
                }
            }
        } else {
            val fallback = noHeaderFallback(nonBlankRows, options)
            if (fallback == null) {
                fileIssues += ImportIssue(
                    ImportIssueCode.NO_NAME_COLUMN, ImportIssueSeverity.ERROR,
                    "لم يُعثر على صف عناوين فيه عمود «الاسم» في أول " +
                        "$HEADER_SCAN_ROWS صفًا؛ تأكد أن الكشف فيه صف عناوين " +
                        "مثل: م | الاسم | أسبوع 1 | أسبوع 2، أو خانات " +
                        "تقييم/واجب/مواظبة/مجموع تحت كل أسبوع."
                )
                return preview(format, fileName, table, null, emptyList(), emptyList(), fileIssues, 0)
            }
            columns = fallback
            headerRowNumber = null
            dataRows = table.rows
            fileIssues += ImportIssue(
                ImportIssueCode.NO_HEADER_ROW, ImportIssueSeverity.WARNING,
                if (fallback.size == 1) {
                    "لا يوجد صف عناوين؛ اعتُبر العمود الوحيد أسماء طلاب بلا درجات."
                } else {
                    "لا يوجد صف عناوين؛ اعتُبر العمود الأول رقم جلوس والثاني اسم الطالب."
                }
            )
        }

        val built = buildRows(dataRows, columns, existingStudents, options)
        fileIssues += built.warnings
        if (built.rows.isEmpty()) {
            fileIssues += ImportIssue(
                ImportIssueCode.EMPTY_FILE, ImportIssueSeverity.ERROR,
                "لا توجد صفوف طلاب بعد صف العناوين."
            )
        }
        return preview(
            format, fileName, table, headerRowNumber, columns,
            built.rows, fileIssues, built.skippedRowCount
        )
    }

    private fun preview(
        format: ImportSourceFormat,
        fileName: String?,
        table: RawTable,
        headerRowNumber: Int?,
        columns: List<DetectedColumn>,
        rows: List<ImportRow>,
        fileIssues: List<ImportIssue>,
        skippedRowCount: Int
    ): ImportPreview = ImportPreview(
        format = format,
        fileName = fileName,
        sheetName = table.sheetName,
        sheetNames = table.sheetNames,
        delimiter = table.delimiter,
        encodingName = table.encodingName,
        headerRowNumber = headerRowNumber,
        columns = columns,
        rows = rows,
        fileIssues = fileIssues,
        skippedRowCount = skippedRowCount
    )

    /**
     * بلا عناوين لا يُخمَّن إلا الشكلان الواضحان: عمود أسماء واحد، أو
     * عمودا رقم+اسم. ما عدا ذلك خطأ صريح بدل تفسير خاطئ للدرجات.
     */
    private fun noHeaderFallback(
        nonBlankRows: List<RawRow>,
        options: ImportOptions
    ): List<DetectedColumn>? {
        val sample = nonBlankRows.take(20)
        val width = sample.maxOf { it.cells.size }
        fun mostly(predicate: (RawRow) -> Boolean): Boolean =
            sample.count(predicate) >= (sample.size * 4 + 4) / 5
        return when {
            width == 1 && mostly { parseNumber(it.cell(0)) == null && it.cell(0).isNotEmpty() } ->
                listOf(DetectedColumn(0, "", ImportColumnKind.NAME))
            width == 2 && mostly {
                parseSeat(it.cell(0)) != null && it.cell(1).isNotEmpty() &&
                    parseNumber(it.cell(1)) == null
            } -> listOf(
                DetectedColumn(0, "", ImportColumnKind.SEAT_NUMBER),
                DetectedColumn(1, "", ImportColumnKind.NAME)
            )
            else -> null
        }
    }

    // ---------- كشف صف العناوين والأعمدة ----------

    private data class HeaderBlock(
        val topIndex: Int,
        val dataStartIndex: Int,
        val columns: List<DetectedColumn>,
        val warnings: List<ImportIssue>,
        val score: Int
    )

    private data class ClassifiedHeader(
        val columns: List<DetectedColumn>,
        val warnings: List<ImportIssue>,
        val score: Int,
        val hasName: Boolean
    )

    /**
     * مسح أول صفوف بحثًا عن أفضل كتلة عناوين: صف واحد، أو صفان
     * (عنوان أسبوع فوق خانات، أو عناوين فوق صف نهايات عظمى).
     * الصفوف العنوانية فوق الكشف (مدرسة/فصل/مادة) تُتخطى تلقائيًا.
     */
    private fun detectHeader(rows: List<RawRow>, options: ImportOptions): HeaderBlock? {
        var best: HeaderBlock? = null
        val scanLimit = minOf(rows.size, HEADER_SCAN_ROWS)
        for (i in 0 until scanLimit) {
            if (rows[i].isBlank) continue
            val candidates = mutableListOf<HeaderBlock>()
            // زوج صفين أولًا: إن تعادل مع الصف المفرد فهو الأغنى سياقًا.
            if (i + 1 < rows.size && !rows[i + 1].isBlank && isPlausibleHeaderPair(rows[i], rows[i + 1])) {
                val classified = classifyHeader(rows[i], rows[i + 1], options)
                if (classified.hasName) {
                    candidates += HeaderBlock(
                        topIndex = i, dataStartIndex = i + 2,
                        columns = classified.columns, warnings = classified.warnings,
                        score = classified.score
                    )
                }
            }
            val single = classifyHeader(null, rows[i], options)
            if (single.hasName) {
                candidates += HeaderBlock(
                    topIndex = i, dataStartIndex = i + 1,
                    columns = single.columns, warnings = single.warnings,
                    score = single.score
                )
            }
            for (candidate in candidates) {
                if (best == null || candidate.score > best!!.score) best = candidate
            }
        }
        return best
    }

    /** زوج معقول: العلوي فيه أسبوع/اسم/رقم، والسفلي فيه خانات أو اسم. */
    private fun isPlausibleHeaderPair(top: RawRow, bottom: RawRow): Boolean {
        val topHasContext = top.cells.any { cell ->
            val n = normalizeHeader(cell)
            extractWeek(n) != null || isNameHeader(n) || isSeatHeader(cell, n)
        }
        val bottomHasHeaders = bottom.cells.any { cell ->
            val n = normalizeHeader(cell)
            gradeKindOf(n) != null || isNameHeader(n) || isSeatHeader(cell, n)
        }
        return topHasContext && bottomHasHeaders
    }

    /**
     * تصنيف أعمدة كتلة عناوين. الصف السفلي هو الأساس؛ العلوي يمدّ
     * سياق الأسبوع للخانات تحته (مع امتداد العنوان المدمج يمينًا فوق
     * الخلايا الفارغة)، أو يكون هو العناوين إن كان السفلي صف نهايات.
     */
    private fun classifyHeader(
        top: RawRow?,
        bottom: RawRow,
        options: ImportOptions
    ): ClassifiedHeader {
        val width = maxOf(top?.cells?.size ?: 0, bottom.cells.size)
        val warnings = mutableListOf<ImportIssue>()
        val unknownHeaders = mutableListOf<String>()
        val columns = mutableListOf<DetectedColumn>()
        val assigned = mutableSetOf<Pair<ImportColumnKind, Int>>()
        var nameAssigned = false
        var seatAssigned = false
        var sequenceWeek = options.defaultWeek
        var usedSequentialWeeks = false
        var usedTitleWeek = false
        var explicitWeekColumns = 0
        var gradeColumns = 0
        var titleWeekContext: Int? = null

        for (index in 0 until width) {
            val bottomHeader = bottom.cell(index)
            val topHeader = top?.cell(index) ?: ""
            // امتداد عنوان الأسبوع المدمج فوق الخلايا الفارغة يمينًا.
            if (topHeader.isNotEmpty()) {
                titleWeekContext = extractWeek(normalizeHeader(topHeader))
            }
            val displayHeader = bottomHeader.ifEmpty { topHeader }
            val bottomNorm = normalizeHeader(bottomHeader)
            val topNorm = normalizeHeader(topHeader)

            fun ignored(unknown: Boolean = false) {
                columns += DetectedColumn(index, displayHeader, ImportColumnKind.IGNORED)
                if (unknown && displayHeader.isNotEmpty()) unknownHeaders += displayHeader
            }

            // الاسم ورقم الجلوس أولًا حتى لا تلتبس بعناوين الدرجات.
            // السفلي الفارغ أو رقم نهاية عظمى: العنوان الحقيقي في العلوي.
            val bottomIsSubRow = bottomHeader.isEmpty() || isPureNumber(bottomNorm)
            val nameHere = isNameHeader(bottomNorm) ||
                (bottomIsSubRow && isNameHeader(topNorm))
            val seatHere = isSeatHeader(bottomHeader, bottomNorm) ||
                (bottomIsSubRow && isSeatHeader(topHeader, topNorm))
            when {
                nameHere && !nameAssigned -> {
                    nameAssigned = true
                    columns += DetectedColumn(index, displayHeader, ImportColumnKind.NAME)
                    continue
                }
                seatHere && !seatAssigned && !nameHere -> {
                    seatAssigned = true
                    columns += DetectedColumn(index, displayHeader, ImportColumnKind.SEAT_NUMBER)
                    continue
                }
                nameHere || seatHere -> {
                    warnings += columnIgnoredWarning(
                        index, displayHeader,
                        "عمود «$displayHeader» مكرر؛ اعتُمد الأول وتُرك هذا."
                    )
                    ignored()
                    continue
                }
            }

            // نوع الخانة: من السفلي، أو من العلوي إن كان السفلي فارغًا
            // أو رقم نهاية عظمى تحت عنوان خانة.
            var kind: ImportColumnKind? = null
            var headerForWeek = bottomNorm
            if (bottomIsSubRow && gradeKindOf(topNorm) != null) {
                kind = gradeKindOf(topNorm)
                headerForWeek = topNorm
            }
            if (kind == null) {
                kind = gradeKindOf(bottomNorm)
                headerForWeek = bottomNorm
            }
            if (kind == null && extractWeek(bottomNorm) != null &&
                gradeKindOf(bottomNorm) == null
            ) {
                // عنوان «أسبوع N» وحده = مجموع ذلك الأسبوع.
                kind = ImportColumnKind.WEEK_TOTAL
                headerForWeek = bottomNorm
            }
            if (kind == null && bottomHeader.isEmpty() && extractWeek(topNorm) != null) {
                // عنوان أسبوع وحده فوق عمود فارغ العنوان = مجموع الأسبوع.
                kind = ImportColumnKind.WEEK_TOTAL
                headerForWeek = topNorm
            }
            if (kind == null) {
                ignored(unknown = !isKnownIgnored(bottomNorm) && !isKnownIgnored(topNorm) &&
                    bottomHeader.isNotEmpty() && !isPureNumber(bottomNorm))
                continue
            }

            val explicitWeek = extractWeek(headerForWeek)
                ?: extractWeek(bottomNorm)
                ?: titleWeekContext?.also { usedTitleWeek = true }
            val week: Int
            if (explicitWeek != null) {
                week = explicitWeek
                sequenceWeek = explicitWeek
                explicitWeekColumns++
                if (kind to week in assigned) {
                    warnings += columnIgnoredWarning(
                        index, displayHeader,
                        "عمود «$displayHeader» يكرر ${kindLabel(kind)} " +
                            "للأسبوع $week؛ اعتُمد الأول وتُرك هذا."
                    )
                    ignored()
                    continue
                }
            } else {
                // خانة بلا رقم أسبوع: تسلسل من أسبوع البداية، وتكرار
                // الخانة نفسها يبدأ الأسبوع التالي. مجموع مكرر بعد
                // مجاميع أسابيع صريحة = مجموع الكل، يُتجاهل.
                if (kind == ImportColumnKind.WEEK_TOTAL &&
                    (kind to sequenceWeek) in assigned
                ) {
                    warnings += columnIgnoredWarning(
                        index, displayHeader,
                        "عمود «$displayHeader» اعتُبر مجموع الكل لا مجموع " +
                            "أسبوع، فتُرك؛ المجاميع تُحسب من الأسابيع."
                    )
                    ignored()
                    continue
                }
                if ((kind to sequenceWeek) in assigned) {
                    sequenceWeek++
                }
                if (sequenceWeek > 52) {
                    warnings += columnIgnoredWarning(
                        index, displayHeader,
                        "عمود «$displayHeader» تجاوز الأسبوع 52؛ تُرك."
                    )
                    ignored()
                    continue
                }
                week = sequenceWeek
                usedSequentialWeeks = true
            }
            assigned += kind to week
            gradeColumns++
            columns += DetectedColumn(index, displayHeader, kind, week)
        }

        if (unknownHeaders.isNotEmpty()) {
            for (header in unknownHeaders) {
                warnings += ImportIssue(
                    ImportIssueCode.COLUMN_IGNORED, ImportIssueSeverity.WARNING,
                    "عمود غير معروف «$header» تُرك دون استيراد."
                )
            }
        }
        if (usedSequentialWeeks && gradeColumns > 0) {
            warnings += ImportIssue(
                ImportIssueCode.WEEKS_INFERRED_SEQUENTIALLY, ImportIssueSeverity.WARNING,
                "خانات درجات بلا رقم أسبوع؛ نُسبت تسلسليًا بدءًا من " +
                    "الأسبوع ${options.defaultWeek}. غيّر أسبوع البداية إن لزم."
            )
        }
        if (usedTitleWeek && top != null) {
            warnings += ImportIssue(
                ImportIssueCode.WEEK_FROM_TITLE_ROW, ImportIssueSeverity.WARNING,
                "أرقام الأسابيع أُخذت من صف العنوان فوق خانات الدرجات."
            )
        }

        val score = (if (nameAssigned) 100 else 0) +
            gradeColumns * 10 + explicitWeekColumns * 3 +
            (if (seatAssigned) 5 else 0) - unknownHeaders.size
        return ClassifiedHeader(columns, warnings, score, nameAssigned)
    }

    private fun columnIgnoredWarning(index: Int, header: String, message: String): ImportIssue =
        ImportIssue(
            ImportIssueCode.COLUMN_IGNORED, ImportIssueSeverity.WARNING,
            message, columnIndex = index, rawValue = header
        )

    // ---------- مفردات العناوين ----------

    private fun normalizeHeader(header: String): String =
        ArabicText.normalize(header).lowercase(Locale.ROOT)

    private fun isNameHeader(n: String): Boolean {
        if (n.isEmpty()) return false
        val tokens = n.split(' ')
        val excluded = setOf(
            "المدرسه", "مدرسه", "الفصل", "فصل", "الماده", "ماده",
            "المعلم", "معلم", "school", "class", "subject", "teacher"
        )
        if (tokens.any { it in excluded }) return false
        return "اسم" in tokens || "الاسم" in tokens ||
            n == "الطالب" || n == "الطالبه" || n == "student" || n == "name" ||
            n.endsWith(" name") || n.startsWith("student ")
    }

    private fun isSeatHeader(raw: String, n: String): Boolean {
        if (raw.trim() == "#") return true
        if (n.isEmpty() || n.contains("اسبوع") || n.contains("week")) return false
        val tokens = n.split(' ')
        return n in setOf(
            "م", "رقم", "الرقم", "seat", "no", "number", "id", "code",
            "الكود", "كود", "رقم الطالب", "seat number", "student id", "student code"
        ) || "جلوس" in tokens || "مسلسل" in tokens || "التسلسل" in tokens
    }

    /** نوع خانة الدرجة من عنوان مطبّع، أو null إن لم يكن عنوان درجة. */
    private fun gradeKindOf(n: String): ImportColumnKind? {
        if (n.isEmpty()) return null
        val tokens = n.split(' ').toSet()
        return when {
            n.contains("مواظبه") || n.contains("سلوك") || n.contains("حضور") ||
                tokens.any { it in setOf("attendance", "behavior", "behaviour", "conduct") } ->
                ImportColumnKind.WEEK_ATTENDANCE
            n.contains("واجب") || n.contains("كراس") ||
                tokens.any { it in setOf("homework", "assignment") } ->
                ImportColumnKind.WEEK_HOMEWORK
            n.contains("تقييم") || n.contains("تقويم") ||
                tokens.any { it in setOf("assessment", "quiz", "test") } ->
                ImportColumnKind.WEEK_ASSESSMENT
            n.contains("مجموع") || n.contains("اجمالي") || n.contains("درجه") ||
                tokens.any { it in setOf("total", "score", "grade") } ->
                ImportColumnKind.WEEK_TOTAL
            extractWeek(n) != null && (n.contains("اسبوع") || n.contains("week") ||
                isPureNumber(n)) ->
                ImportColumnKind.WEEK_TOTAL
            else -> null
        }
    }

    private fun isKnownIgnored(n: String): Boolean {
        if (n.isEmpty()) return true
        val tokens = n.split(' ').toSet()
        return n.contains("متوسط") || n.contains("ملاحظ") || n.contains("غياب") ||
            n.contains("تقدير") || n.contains("نسبه") || n.contains("تاريخ") ||
            tokens.any {
                it in setOf(
                    "average", "notes", "note", "percent", "percentage", "date",
                    "class", "subject", "school", "teacher", "absent", "absence"
                )
            }
    }

    private fun isPureNumber(n: String): Boolean = n.matches(Regex("""\d+(\.\d+)?"""))

    private val twoWordOrdinals = listOf(
        "الحادي عشر" to 11, "الثاني عشر" to 12, "الثالث عشر" to 13,
        "الرابع عشر" to 14, "الخامس عشر" to 15, "السادس عشر" to 16
    )

    private val ordinals = mapOf(
        "الاول" to 1, "الاولي" to 1, "الثاني" to 2, "الثانيه" to 2,
        "الثالث" to 3, "الرابع" to 4, "الخامس" to 5, "السادس" to 6,
        "السابع" to 7, "الثامن" to 8, "التاسع" to 9, "العاشر" to 10
    )

    /** رقم الأسبوع من عنوان مطبّع: «أسبوع ٣» أو «الأسبوع الأول» أو week 2 أو w2 أو رقم وحده. */
    private fun extractWeek(n: String): Int? {
        if (n.isEmpty()) return null
        Regex("""(?:ال)?اسبوع\s*(\d{1,2})""").find(n)?.let {
            return it.groupValues[1].toIntOrNull()?.takeIf { week -> week in 1..52 }
        }
        Regex("""\bweek\s*(\d{1,2})\b""").find(n)?.let {
            return it.groupValues[1].toIntOrNull()?.takeIf { week -> week in 1..52 }
        }
        Regex("""\bw(\d{1,2})\b""").find(n)?.let {
            return it.groupValues[1].toIntOrNull()?.takeIf { week -> week in 1..52 }
        }
        if (n.contains("اسبوع")) {
            for ((phrase, week) in twoWordOrdinals) {
                if (n.contains(phrase)) return week
            }
            val tokens = n.split(' ')
            for (token in tokens) {
                ordinals[token]?.let { return it }
            }
        }
        if (n.matches(Regex("""\d{1,2}"""))) {
            return n.toIntOrNull()?.takeIf { it in 1..52 }
        }
        return null
    }

    private fun kindLabel(kind: ImportColumnKind): String = when (kind) {
        ImportColumnKind.WEEK_ASSESSMENT -> "التقييم"
        ImportColumnKind.WEEK_HOMEWORK -> "الواجب"
        ImportColumnKind.WEEK_ATTENDANCE -> "المواظبة"
        ImportColumnKind.WEEK_TOTAL -> "المجموع"
        ImportColumnKind.SEAT_NUMBER -> "رقم الجلوس"
        ImportColumnKind.NAME -> "الاسم"
        ImportColumnKind.IGNORED -> "العمود"
    }

    private fun maxOfKind(kind: ImportColumnKind, options: ImportOptions): Double = when (kind) {
        ImportColumnKind.WEEK_ASSESSMENT -> options.maxAssessment
        ImportColumnKind.WEEK_HOMEWORK -> options.maxHomework
        ImportColumnKind.WEEK_ATTENDANCE -> options.maxAttendance
        else -> options.maxTotal
    }

    // ---------- صفوف البيانات والتحقق والمطابقة ----------

    private data class BuiltRows(
        val rows: List<ImportRow>,
        val warnings: List<ImportIssue>,
        val skippedRowCount: Int
    )

    private fun buildRows(
        dataRows: List<RawRow>,
        columns: List<DetectedColumn>,
        existingStudents: List<Student>,
        options: ImportOptions
    ): BuiltRows {
        val nameColumn = columns.first { it.kind == ImportColumnKind.NAME }
        val seatColumn = columns.firstOrNull { it.kind == ImportColumnKind.SEAT_NUMBER }
        val gradeColumns = columns.filter { it.week != null }
        val detectedWeeks = gradeColumns.mapNotNull { it.week }.distinct().sorted()

        val existingByExact = existingStudents.groupBy { it.name.trim() }
        val existingByNormalized = existingStudents.groupBy {
            ArabicText.normalize(it.name).lowercase(Locale.ROOT)
        }

        val rows = mutableListOf<ImportRow>()
        val warnings = mutableListOf<ImportIssue>()
        val seenNames = mutableMapOf<String, Int>()
        val seenSeats = mutableMapOf<Int, Int>()
        var skipped = 0
        var skippedNonBlank = 0
        var truncated = 0

        for (rawRow in dataRows) {
            if (rawRow.isBlank) {
                skipped++
                continue
            }
            if (rows.size >= options.maxDataRows) {
                truncated++
                continue
            }
            val name = rawRow.cell(nameColumn.index).replace(Regex("""\s+"""), " ").trim()
            val nameNorm = ArabicText.normalize(name).lowercase(Locale.ROOT)
            val seatRaw = seatColumn?.let { rawRow.cell(it.index) } ?: ""
            val hasGradeValues = gradeColumns.any { rawRow.cell(it.index).isNotEmpty() }

            // صفوف ليست طلابًا: تذييل مجموع/متوسط، عناوين مكررة،
            // توقيع معلم/مدير، أو صف النهاية العظمى.
            // التوقيع/النهاية العظمى قد يقعا في أي عمود لا عمود الاسم فقط.
            val rowTextNorm = rawRow.cells.joinToString(" ") {
                ArabicText.normalize(it).lowercase(Locale.ROOT)
            }
            val footerLabels = setOf(
                "المجموع", "الاجمالي", "المتوسط", "total", "average", "المجموع العام"
            )
            val seatNorm = ArabicText.normalize(seatRaw).lowercase(Locale.ROOT)
            val isFooter = nameNorm in footerLabels || seatNorm in footerLabels || rowTextNorm.contains("النهايه") || rowTextNorm.contains("العظمي") ||
                (isNameHeader(nameNorm) &&
                    (seatRaw.isEmpty() || isSeatHeader(seatRaw, normalizeHeader(seatRaw)))) ||
                (!hasGradeValues && (name.isEmpty() || seatRaw.isEmpty()) &&
                    rowTextNorm.split(' ').any {
                        it in setOf("معلم", "المعلم", "مدير", "المدير", "توقيع", "يعتمد", "وكيل")
                    })
            if (isFooter) {
                skipped++
                skippedNonBlank++
                continue
            }
            if (name.isEmpty() && seatRaw.isEmpty() && !hasGradeValues) {
                skipped++
                skippedNonBlank++
                continue
            }

            val issues = mutableListOf<ImportIssue>()

            if (name.isEmpty()) {
                issues += ImportIssue(
                    ImportIssueCode.MISSING_NAME, ImportIssueSeverity.ERROR,
                    "الاسم مفقود في الصف ${rawRow.number} رغم وجود بيانات فيه.",
                    columnIndex = nameColumn.index
                )
            } else {
                if (parseNumber(name) != null) {
                    issues += ImportIssue(
                        ImportIssueCode.NAME_IS_NUMBER, ImportIssueSeverity.WARNING,
                        "الاسم «$name» رقم؛ غالبًا الأعمدة مزاحة في هذا الصف.",
                        columnIndex = nameColumn.index, rawValue = name
                    )
                }
                val firstRow = seenNames[nameNorm]
                if (firstRow != null) {
                    issues += ImportIssue(
                        ImportIssueCode.DUPLICATE_NAME, ImportIssueSeverity.ERROR,
                        "الاسم «$name» مكرر؛ ورد أول مرة في الصف $firstRow.",
                        columnIndex = nameColumn.index, rawValue = name
                    )
                } else {
                    seenNames[nameNorm] = rawRow.number
                }
            }

            var seatNumber: Int? = null
            if (seatRaw.isNotEmpty()) {
                seatNumber = parseSeat(seatRaw)
                if (seatNumber == null) {
                    issues += ImportIssue(
                        ImportIssueCode.SEAT_NOT_NUMBER, ImportIssueSeverity.WARNING,
                        "رقم الجلوس «$seatRaw» ليس رقمًا صحيحًا؛ تُرك فارغًا.",
                        columnIndex = seatColumn?.index, rawValue = seatRaw
                    )
                } else {
                    val firstRow = seenSeats[seatNumber]
                    if (firstRow != null) {
                        issues += ImportIssue(
                            ImportIssueCode.DUPLICATE_SEAT, ImportIssueSeverity.ERROR,
                            "رقم الجلوس $seatNumber مكرر؛ ورد أول مرة في الصف $firstRow.",
                            columnIndex = seatColumn?.index, rawValue = seatRaw
                        )
                    } else {
                        seenSeats[seatNumber] = rawRow.number
                    }
                }
            }

            val weeks = detectedWeeks.map { week ->
                buildWeekGrades(rawRow, gradeColumns.filter { it.week == week }, week, options, issues)
            }

            if (rawRow.cells.size > columns.size &&
                rawRow.cells.drop(columns.size).any { it.isNotEmpty() }
            ) {
                issues += ImportIssue(
                    ImportIssueCode.EXTRA_CELLS, ImportIssueSeverity.WARNING,
                    "في الصف ${rawRow.number} قيم في أعمدة زائدة عن العناوين؛ تُركت."
                )
            }

            val match = matchName(name, nameNorm, existingByExact, existingByNormalized)
            if (match is NameImportMatch.Ambiguous) {
                issues += ImportIssue(
                    ImportIssueCode.AMBIGUOUS_MATCH, ImportIssueSeverity.WARNING,
                    "الاسم «$name» يطابق أكثر من طالب موجود (" +
                        match.candidates.joinToString("، ") { it.name } +
                        ")؛ اختر المقصود يدويًا قبل الحفظ.",
                    columnIndex = nameColumn.index, rawValue = name
                )
            }
            val matchedStudent = when (match) {
                is NameImportMatch.Exact ->
                    existingStudents.firstOrNull { it.id == match.studentId }
                is NameImportMatch.Normalized ->
                    existingStudents.firstOrNull { it.id == match.studentId }
                else -> null
            }
            if (matchedStudent?.seatNumber != null && seatNumber != null &&
                matchedStudent.seatNumber != seatNumber
            ) {
                issues += ImportIssue(
                    ImportIssueCode.SEAT_DIFFERS_FROM_EXISTING, ImportIssueSeverity.WARNING,
                    "رقم جلوس «$name» في الملف $seatNumber ويختلف عن " +
                        "المسجل ${matchedStudent.seatNumber}.",
                    columnIndex = seatColumn?.index, rawValue = seatRaw
                )
            }

            rows += ImportRow(
                sourceRowNumber = rawRow.number,
                seatNumber = seatNumber,
                name = name,
                weeks = weeks,
                match = match,
                issues = issues
            )
        }

        if (skippedNonBlank > 0) {
            warnings += ImportIssue(
                ImportIssueCode.ROWS_SKIPPED, ImportIssueSeverity.WARNING,
                "تم تخطي $skippedNonBlank صفًا ليست طلابًا " +
                    "(تذييل أو توقيع أو عناوين مكررة أو نهاية عظمى)."
            )
        }
        if (truncated > 0) {
            warnings += ImportIssue(
                ImportIssueCode.ROWS_SKIPPED, ImportIssueSeverity.WARNING,
                "تجاوز الملف حد ${options.maxDataRows} صف طالب؛ " +
                    "لم تُقرأ $truncated صفًا أخيرة."
            )
        }
        return BuiltRows(rows, warnings, skipped)
    }

    private fun buildWeekGrades(
        rawRow: RawRow,
        weekColumns: List<DetectedColumn>,
        week: Int,
        options: ImportOptions,
        issues: MutableList<ImportIssue>
    ): WeekGrades {
        var assessment: Double? = null
        var homework: Double? = null
        var attendance: Double? = null
        var total: Double? = null
        var absentMark = false

        for (column in weekColumns) {
            val raw = rawRow.cell(column.index)
            if (raw.isEmpty() || raw in setOf("—", "-", "–", "غير مرصود")) continue
            if (ArabicText.normalize(raw) in setOf("غ", "غياب", "غايب", "absent")) {
                absentMark = true
                continue
            }
            val value = parseNumber(raw)
            if (value == null) {
                issues += ImportIssue(
                    ImportIssueCode.GRADE_NOT_NUMBER, ImportIssueSeverity.ERROR,
                    "${kindLabel(column.kind)} في الأسبوع $week قيمته " +
                        "«$raw» ليست رقمًا ولا «غ».",
                    columnIndex = column.index, week = week, rawValue = raw
                )
                continue
            }
            val max = maxOfKind(column.kind, options)
            if (value < 0.0 || value > max) {
                issues += ImportIssue(
                    ImportIssueCode.GRADE_OUT_OF_RANGE, ImportIssueSeverity.ERROR,
                    "${kindLabel(column.kind)} في الأسبوع $week قيمته " +
                        "${formatGrade(value)} خارج الحدود من صفر إلى " +
                        "${formatGrade(max)}؛ لم تُقصّ القيمة.",
                    columnIndex = column.index, week = week, rawValue = raw
                )
            }
            when (column.kind) {
                ImportColumnKind.WEEK_ASSESSMENT -> assessment = value
                ImportColumnKind.WEEK_HOMEWORK -> homework = value
                ImportColumnKind.WEEK_ATTENDANCE -> attendance = value
                ImportColumnKind.WEEK_TOTAL -> total = value
                else -> Unit
            }
        }

        val hasNumeric = assessment != null || homework != null ||
            attendance != null || total != null
        if (absentMark && hasNumeric) {
            issues += ImportIssue(
                ImportIssueCode.ABSENT_WITH_GRADES, ImportIssueSeverity.WARNING,
                "الأسبوع $week فيه غياب ودرجة رقمية معًا؛ أُبقي الرقم " +
                    "وأُلغي الغياب في المعاينة.",
                week = week
            )
        }
        val grades = WeekGrades(
            week = week,
            assessment = assessment,
            homework = homework,
            attendance = attendance,
            total = total,
            absent = absentMark && !hasNumeric
        )
        if (grades.totalMismatch) {
            val sum = grades.componentSum!!
            issues += ImportIssue(
                ImportIssueCode.TOTAL_MISMATCH, ImportIssueSeverity.WARNING,
                "مجموع الأسبوع $week المكتوب ${formatGrade(total!!)} لا يساوي " +
                    "مجموع الخانات ${formatGrade(sum)}؛ أُبقيا كما هما للمراجعة.",
                week = week
            )
        }
        return grades
    }

    /**
     * مطابقة بلا تخمين: حرفية أولًا ثم مطبّعة، وتعدد المرشحين في أي
     * مستوى = غامض. لا اسم أول وحده ولا مسافة تحرير.
     */
    private fun matchName(
        name: String,
        nameNorm: String,
        existingByExact: Map<String, List<Student>>,
        existingByNormalized: Map<String, List<Student>>
    ): NameImportMatch {
        if (name.isEmpty()) return NameImportMatch.NewStudent
        val exact = existingByExact[name].orEmpty()
        if (exact.size == 1) {
            return NameImportMatch.Exact(exact[0].id, exact[0].name)
        }
        if (exact.size > 1) return ambiguous(exact)
        val normalized = existingByNormalized[nameNorm].orEmpty()
        return when {
            normalized.size == 1 ->
                NameImportMatch.Normalized(normalized[0].id, normalized[0].name)
            normalized.size > 1 -> ambiguous(normalized)
            else -> NameImportMatch.NewStudent
        }
    }

    private fun ambiguous(candidates: List<Student>): NameImportMatch.Ambiguous =
        NameImportMatch.Ambiguous(
            candidates.map { ExistingCandidate(it.id, it.name, it.seatNumber) }
        )

    // ---------- أرقام ----------

    /**
     * رقم من خلية: أرقام لاتينية/هندية/فارسية، فاصلة عشرية عربية أو
     * فاصلة بين رقمين (18,5)، وسالب. ما عدا ذلك null بلا تخمين
     * (نسبة مئوية وكسور 18/20 لا تُفسَّر).
     */
    internal fun parseNumber(raw: String): Double? {
        var text = ArabicText.normalizeDigits(raw.trim())
            .replace(" ", "")
            .replace("\u00A0", "")
        if (text.matches(Regex("""-?\d+,\d+"""))) {
            text = text.replace(',', '.')
        }
        if (!text.matches(Regex("""-?\d+(\.\d+)?([eE][+-]?\d+)?"""))) return null
        val value = text.toDoubleOrNull() ?: return null
        return if (value.isFinite()) value else null
    }

    private fun parseSeat(raw: String): Int? {
        val value = parseNumber(raw) ?: return null
        if (abs(value - Math.round(value)) > 1e-9) return null
        val seat = Math.round(value).toInt()
        return seat.takeIf { it in 1..99999 }
    }
}
