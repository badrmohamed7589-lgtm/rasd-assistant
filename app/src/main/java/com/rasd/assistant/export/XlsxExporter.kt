package com.rasd.assistant.export

import com.rasd.assistant.domain.GradeComponent
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.WeekGrade
import com.rasd.assistant.domain.roundedAverage
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * مُصدِّر XLSX حقيقي وخفيف بلا أي مكتبة: حزمة ZIP من ملفات XML
 * (OOXML) عبر java.util.zip فقط. النصوص inlineStr، والدرجات والمجاميع
 * والمتوسطات خلايا رقمية بتنسيق، والورقة RTL مع تجميد الصف الأول.
 * نقي تمامًا (بلا أندرويد) وقابل لاختبار الوحدة.
 */
object XlsxExporter {

    /**
     * كشف فصل أفقي في ورقة واحدة باسم الفصل: لكل أسبوع في
     * [ClassExportData.allowedWeeks] أربعة أعمدة بنفس مربعات السجل
     * (تقييم/واجب/مواظبة/مجموع)، ودرجات خارجها مستبعدة، ومتوسط
     * ÷المقسوم عليه الفعلي مقربًا للعرض، واليدوي منه نص مميز بـ«*».
     */
    fun exportClassXlsx(data: ClassExportData): ByteArray =
        buildWorkbook(listOf(classSheet(data)), title = "كشف درجات ${data.className}")

    /** تقرير طالب عمودي في ورقة واحدة. */
    fun exportStudentXlsx(data: ClassExportData, student: StudentExportData): ByteArray =
        buildWorkbook(listOf(studentSheet(data, student)), title = "تقرير ${student.name}")

    /** سجل التعديلات في ورقة واحدة. */
    fun exportEditLogXlsx(logs: List<EditLogExportData>): ByteArray =
        buildWorkbook(listOf(editLogSheet(logs)), title = "سجل التعديلات")

    /** مصنف كامل: كشف الفصل + سجل التعديلات في ملف واحد. */
    fun exportWorkbookXlsx(data: ClassExportData, logs: List<EditLogExportData>): ByteArray =
        buildWorkbook(
            listOf(classSheet(data), editLogSheet(logs)),
            title = "كشف درجات ${data.className}"
        )

    // ---- بناء الأوراق من النماذج ----

    private fun classSheet(data: ClassExportData): Sheet {
        val rows = mutableListOf<List<Cell>>()
        rows += ExportFormat.classHeaders(data.allowedWeeks, data.divisor)
            .map { Cell.Text(it, Style.HEADER) }
        data.students.forEachIndexed { index, student ->
            val result = student.averageOver(data.allowedWeeks, data.divisor)
            rows += listOf(
                Cell.Number((index + 1).toDouble(), Style.CENTER),
                Cell.Text(student.name, Style.RIGHT)
            ) + data.allowedWeeks.flatMap { weekCells(student.weekGradeOf(it)) } + listOf(
                Cell.Number(result.sum, Style.GRADE_NUMBER),
                averageCell(data, student.id, result.average),
                result.observedAverage?.let {
                    Cell.Number(roundedAverage(it, data.rounding), Style.AVERAGE_NUMBER)
                } ?: Cell.Text("—", Style.CENTER),
                Cell.Number(result.absentCount.toDouble(), Style.CENTER)
            )
        }
        if (data.hasAverageOverrides) {
            rows += listOf(
                Cell.Text(ExportFormat.AVERAGE_OVERRIDE_FOOTNOTE, Style.LABEL)
            )
        }
        if (data.hasLegacyTotals) {
            rows += listOf(
                Cell.Text(ExportFormat.LEGACY_TOTAL_FOOTNOTE, Style.LABEL)
            )
        }
        val printHeader = listOf(data.schoolName, data.className, data.periodLabel)
            .filter { it.isNotBlank() }.joinToString(" — ")
        return Sheet(
            name = data.className.ifBlank { "كشف الفصل" },
            rows = rows,
            columnWidths = listOf(6.0, 32.0) +
                data.allowedWeeks.flatMap { listOf(11.0, 9.0, 11.0, 10.0) } +
                listOf(12.0, 13.0, 15.0, 11.0),
            printHeader = printHeader
        )
    }

    private fun studentSheet(data: ClassExportData, student: StudentExportData): Sheet {
        val result = student.averageOver(data.allowedWeeks, data.divisor)
        val rows = mutableListOf<List<Cell>>()
        rows += listOf(Cell.Text("تقرير طالب", Style.TITLE))
        rows += listOf(Cell.Text("الاسم", Style.LABEL), Cell.Text(student.name, Style.RIGHT))
        rows += listOf(Cell.Text("الفصل", Style.LABEL), Cell.Text(data.className, Style.RIGHT))
        if (data.schoolName.isNotBlank()) {
            rows += listOf(Cell.Text("المدرسة", Style.LABEL), Cell.Text(data.schoolName, Style.RIGHT))
        }
        if (data.periodLabel.isNotBlank()) {
            rows += listOf(Cell.Text("الفترة", Style.LABEL), Cell.Text(data.periodLabel, Style.RIGHT))
        }
        rows += listOf(
            Cell.Text("النهاية العظمى", Style.LABEL),
            Cell.Number(data.maxScore, Style.GRADE_NUMBER)
        )
        rows.add(emptyList())
        rows += ExportFormat.studentWeekHeaders()
            .map { Cell.Text(it, Style.HEADER) }
        for (week in data.allowedWeeks) {
            rows += listOf(Cell.Text("أسبوع $week", Style.CENTER)) +
                weekCells(student.weekGradeOf(week))
        }
        rows.add(emptyList())
        rows += listOf(Cell.Text("المجموع الكلي", Style.LABEL), Cell.Number(result.sum, Style.GRADE_NUMBER))
        rows += listOf(
            Cell.Text(
                ExportFormat.averageLabel(data.allowedWeeks, data.divisor),
                Style.LABEL
            ),
            averageCell(data, student.id, result.average)
        )
        if (student.id in data.averageOverrides) {
            rows += listOf(
                Cell.Text(ExportFormat.AVERAGE_OVERRIDE_FOOTNOTE, Style.LABEL)
            )
        }
        rows += listOf(
            Cell.Text("المتوسط المرصود", Style.LABEL),
            result.observedAverage?.let {
                Cell.Number(roundedAverage(it, data.rounding), Style.AVERAGE_NUMBER)
            } ?: Cell.Text("—", Style.CENTER)
        )
        rows += listOf(
            Cell.Text("عدد الغياب", Style.LABEL),
            Cell.Number(result.absentCount.toDouble(), Style.CENTER)
        )
        rows += listOf(
            Cell.Text("أسابيع مرصودة", Style.LABEL),
            Cell.Number(result.observedCount.toDouble(), Style.CENTER)
        )
        return Sheet(
            name = student.name.ifBlank { "تقرير طالب" },
            rows = rows,
            columnWidths = listOf(22.0, 16.0, 14.0, 16.0, 14.0),
            merges = listOf("A1:E1"),
            landscape = false
        )
    }

    private fun editLogSheet(logs: List<EditLogExportData>): Sheet {
        val rows = mutableListOf<List<Cell>>()
        rows += listOf("الوقت", "الإجراء", "الفصل", "الطالب", "الأسبوع", "الخانة", "القيمة القديمة", "القيمة الجديدة", "المصدر")
            .map { Cell.Text(it, Style.HEADER) }
        for (log in logs) {
            rows += listOf(
                Cell.Text(CsvExporter.formatTimestamp(log.timestampMillis), Style.CENTER),
                Cell.Text(log.action, Style.CENTER),
                Cell.Text(log.className, Style.RIGHT),
                Cell.Text(log.studentName, Style.RIGHT),
                log.week?.let { Cell.Number(it.toDouble(), Style.CENTER) }
                    ?: Cell.Text("—", Style.CENTER),
                Cell.Text(log.component.ifBlank { "—" }, Style.CENTER),
                Cell.Text(log.oldValue.ifBlank { "—" }, Style.CENTER),
                Cell.Text(log.newValue.ifBlank { "—" }, Style.CENTER),
                Cell.Text(log.source, Style.CENTER)
            )
        }
        return Sheet(
            name = "سجل التعديلات",
            rows = rows,
            columnWidths = listOf(18.0, 16.0, 16.0, 30.0, 10.0, 12.0, 14.0, 14.0, 12.0)
        )
    }

    /**
     * خلية المتوسط: رقمية بالقيمة المقربة للعرض، إلا اليدوي (override)
     * فخلية نصية «القيمة*» حتى لا يضيع التمييز داخل رقم.
     */
    private fun averageCell(
        data: ClassExportData,
        studentId: String,
        computedAverage: Double
    ): Cell {
        val override = data.averageOverrides[studentId]
        return if (override != null) {
            Cell.Text(
                ExportFormat.average(computedAverage, data.rounding, override),
                Style.CENTER
            )
        } else {
            Cell.Number(
                roundedAverage(computedAverage, data.rounding),
                Style.AVERAGE_NUMBER
            )
        }
    }

    /** الدرجة المرصودة خلية رقمية، والغياب/غير المرصود رمز نصي «غ»/«—». */
    private fun gradeCell(state: GradeState): Cell = when (state) {
        is GradeState.Recorded -> Cell.Number(state.value, Style.GRADE_NUMBER)
        else -> Cell.Text(state.displaySymbol, Style.CENTER)
    }

    /**
     * خلايا أسبوع الأربع: تقييم، واجب، مواظبة، مجموع.
     * الحاضر خلية رقمية، والغائب/غير المرصود/خانة المجموع القديم
     * رمز نصي «غ»/«—» كما في CSV تمامًا.
     */
    private fun weekCells(weekGrade: WeekGrade): List<Cell> =
        GradeComponent.entries.map { component ->
            val value = if (weekGrade.isDeleted || weekGrade.isAbsent) null
            else weekGrade.components[component]
            value?.let { Cell.Number(it, Style.GRADE_NUMBER) }
                ?: Cell.Text(weekGrade.componentSymbol(component), Style.CENTER)
        } + gradeCell(weekGrade.toGradeState())

    // ---- نموذج ورقة داخلي ----

    private enum class Style(val index: Int) {
        DEFAULT(0), HEADER(1), RIGHT(2), CENTER(3),
        GRADE_NUMBER(4), AVERAGE_NUMBER(5), TITLE(6), LABEL(7)
    }

    private sealed class Cell {
        abstract val style: Style
        data class Text(val value: String, override val style: Style) : Cell()
        data class Number(val value: Double, override val style: Style) : Cell()
    }

    private data class Sheet(
        val name: String,
        val rows: List<List<Cell>>,
        val columnWidths: List<Double>,
        val merges: List<String> = emptyList(),
        val landscape: Boolean = true,
        val printHeader: String = ""
    )

    // ---- تجميع حزمة OOXML ----

    private fun buildWorkbook(sheets: List<Sheet>, title: String): ByteArray {
        val named = dedupeSheetNames(sheets)
        val entries = linkedMapOf<String, String>()
        entries["[Content_Types].xml"] = contentTypes(named.size)
        entries["_rels/.rels"] = rootRels()
        entries["docProps/core.xml"] = coreProps(title)
        entries["xl/workbook.xml"] = workbookXml(named)
        entries["xl/_rels/workbook.xml.rels"] = workbookRels(named.size)
        entries["xl/styles.xml"] = stylesXml()
        named.forEachIndexed { i, sheet ->
            entries["xl/worksheets/sheet${i + 1}.xml"] = sheetXml(sheet)
        }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((path, xml) in entries) {
                val entry = ZipEntry(path)
                entry.time = ZIP_EPOCH_MILLIS // وقت ثابت: ملف قابل لإعادة الإنتاج
                zip.putNextEntry(entry)
                zip.write(xml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** أسماء أوراق صالحة وفريدة: بلا رموز ممنوعة، و31 حرفًا كحد أقصى. */
    private fun dedupeSheetNames(sheets: List<Sheet>): List<Sheet> {
        val used = mutableSetOf<String>()
        return sheets.map { sheet ->
            var name = sanitizeSheetName(sheet.name)
            if (name in used) {
                var suffix = 2
                while (true) {
                    val tail = " ($suffix)"
                    val candidate = name.take(31 - tail.length).trim() + tail
                    if (candidate !in used) { name = candidate; break }
                    suffix++
                }
            }
            used += name
            sheet.copy(name = name)
        }
    }

    internal fun sanitizeSheetName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\[\\]:*?/\\\\]"), "-").trim().take(31).trim()
        return cleaned.ifBlank { "ورقة" }
    }

    private fun contentTypes(sheetCount: Int): String {
        val sheets = (1..sheetCount).joinToString("") {
            """<Override PartName="/xl/worksheets/sheet$it.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
        }
        return xmlHeader() +
            """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
            """<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""" +
            """<Default Extension="xml" ContentType="application/xml"/>""" +
            """<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""" +
            """<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
            """<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>""" +
            sheets + "</Types>"
    }

    private fun rootRels(): String = xmlHeader() +
        """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
        """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""" +
        """<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>""" +
        "</Relationships>"

    private fun coreProps(title: String): String = xmlHeader() +
        """<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" """ +
        """xmlns:dc="http://purl.org/dc/elements/1.1/">""" +
        "<dc:title>${escapeXml(title)}</dc:title>" +
        "<dc:creator>مساعد الرصد الصوتي</dc:creator></cp:coreProperties>"

    private fun workbookXml(sheets: List<Sheet>): String {
        val sheetTags = sheets.mapIndexed { i, sheet ->
            """<sheet name="${escapeXml(sheet.name)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>"""
        }.joinToString("")
        // تكرار الصف الأول (الرؤوس) في كل صفحة مطبوعة.
        val printTitles = sheets.mapIndexed { i, sheet ->
            val quoted = "'" + sheet.name.replace("'", "''") + "'"
            """<definedName name="_xlnm.Print_Titles" localSheetId="$i">${escapeXml(quoted)}!\$1:\$1</definedName>"""
        }.joinToString("")
        return xmlHeader() +
            """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" """ +
            """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""" +
            """<bookViews><workbookView activeTab="0"/></bookViews>""" +
            "<sheets>$sheetTags</sheets>" +
            "<definedNames>$printTitles</definedNames>" +
            """<calcPr calcId="124519"/></workbook>"""
    }

    private fun workbookRels(sheetCount: Int): String {
        val sheets = (1..sheetCount).joinToString("") {
            """<Relationship Id="rId$it" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$it.xml"/>"""
        }
        return xmlHeader() +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            sheets +
            """<Relationship Id="rId${sheetCount + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""" +
            "</Relationships>"
    }

    private fun stylesXml(): String = xmlHeader() +
        """<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
        """<numFmts count="1"><numFmt numFmtId="164" formatCode="0.##"/></numFmts>""" +
        """<fonts count="4">""" +
        """<font><sz val="11"/><name val="Calibri"/></font>""" +
        """<font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>""" +
        """<font><b/><sz val="14"/><name val="Calibri"/></font>""" +
        """<font><b/><sz val="11"/><name val="Calibri"/></font>""" +
        "</fonts>" +
        """<fills count="3">""" +
        """<fill><patternFill patternType="none"/></fill>""" +
        """<fill><patternFill patternType="gray125"/></fill>""" +
        """<fill><patternFill patternType="solid"><fgColor rgb="FF1F4E79"/><bgColor rgb="FF1F4E79"/></patternFill></fill>""" +
        "</fills>" +
        """<borders count="2">""" +
        "<border><left/><right/><top/><bottom/><diagonal/></border>" +
        """<border><left style="thin"><color rgb="FFB0B0B0"/></left><right style="thin"><color rgb="FFB0B0B0"/></right>""" +
        """<top style="thin"><color rgb="FFB0B0B0"/></top><bottom style="thin"><color rgb="FFB0B0B0"/></bottom><diagonal/></border>""" +
        "</borders>" +
        """<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""" +
        """<cellXfs count="8">""" +
        // 0 افتراضي
        """<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>""" +
        // 1 رأس جدول: عريض أبيض على أزرق داكن، توسيط والتفاف
        """<xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>""" +
        // 2 نص يمين
        """<xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>""" +
        // 3 نص/رقم وسط
        """<xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>""" +
        // 4 درجة/مجموع: 0.##
        """<xf numFmtId="164" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>""" +
        // 5 متوسط: 0.00 (تنسيق مدمج رقم 2)
        """<xf numFmtId="2" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>""" +
        // 6 عنوان
        """<xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>""" +
        // 7 عنوان حقل عريض
        """<xf numFmtId="0" fontId="3" fillId="0" borderId="1" xfId="0" applyFont="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>""" +
        "</cellXfs>" +
        """<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>""" +
        "</styleSheet>"

    private fun sheetXml(sheet: Sheet): String {
        val maxCols = sheet.rows.maxOfOrNull { it.size } ?: 0
        val dimension = if (sheet.rows.isEmpty() || maxCols == 0) "A1"
            else "A1:${columnLetters(maxCols - 1)}${sheet.rows.size}"
        val cols = sheet.columnWidths.mapIndexed { i, width ->
            """<col min="${i + 1}" max="${i + 1}" width="$width" customWidth="1"/>"""
        }.joinToString("")
        val rowsXml = sheet.rows.mapIndexed { r, row ->
            val cells = row.mapIndexed { c, cell -> cellXml(cell, c, r) }.joinToString("")
            """<row r="${r + 1}">$cells</row>"""
        }.joinToString("")
        val merges = if (sheet.merges.isEmpty()) "" else
            """<mergeCells count="${sheet.merges.size}">""" +
                sheet.merges.joinToString("") { """<mergeCell ref="$it"/>""" } + "</mergeCells>"
        val orientation = if (sheet.landscape) "landscape" else "portrait"
        // &C رمز Excel لتوسيط رأس الطباعة، ويُهرب في XML إلى &amp;C
        val headerFooter = if (sheet.printHeader.isBlank()) "" else
            "<headerFooter><oddHeader>&amp;C${escapeXml(sheet.printHeader)}</oddHeader></headerFooter>"
        return xmlHeader() +
            """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
            """<sheetPr><pageSetUpPr fitToPage="1"/></sheetPr>""" +
            """<dimension ref="$dimension"/>""" +
            // RTL + تجميد الصف الأول
            """<sheetViews><sheetView workbookViewId="0" rightToLeft="1">""" +
            """<pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>""" +
            """<selection pane="bottomLeft" activeCell="A2" sqref="A2"/>""" +
            "</sheetView></sheetViews>" +
            """<sheetFormatPr defaultRowHeight="15"/>""" +
            "<cols>$cols</cols>" +
            "<sheetData>$rowsXml</sheetData>" +
            merges +
            """<printOptions horizontalCentered="1"/>""" +
            """<pageMargins left="0.25" right="0.25" top="0.4" bottom="0.4" header="0.2" footer="0.2"/>""" +
            """<pageSetup paperSize="9" orientation="$orientation" fitToWidth="1" fitToHeight="0"/>""" +
            headerFooter +
            "</worksheet>"
    }

    private fun cellXml(cell: Cell, col: Int, row: Int): String {
        val ref = "${columnLetters(col)}${row + 1}"
        val style = cell.style.index
        return when (cell) {
            is Cell.Text ->
                """<c r="$ref" s="$style" t="inlineStr"><is><t xml:space="preserve">${escapeXml(cell.value)}</t></is></c>"""
            is Cell.Number ->
                """<c r="$ref" s="$style"><v>${formatNumber(cell.value)}</v></c>"""
        }
    }

    /** رقم بصيغة XML ثابتة: نقطة عشرية وبلا كسور زائدة. */
    internal fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    /** 0←A، 25←Z، 26←AA. */
    internal fun columnLetters(index: Int): String {
        var n = index
        val sb = StringBuilder()
        do {
            sb.append(('A'.code + n % 26).toChar())
            n = n / 26 - 1
        } while (n >= 0)
        return sb.reverse().toString()
    }

    /**
     * هروب XML مع حذف محارف التحكم غير الصالحة في XML 1.0
     * (عدا التبويب والسطر الجديد)، حتى لا يفسد اسم شاذ الملف كله.
     */
    internal fun escapeXml(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch == '&' -> sb.append("&amp;")
                ch == '<' -> sb.append("&lt;")
                ch == '>' -> sb.append("&gt;")
                ch == '"' -> sb.append("&quot;")
                ch == '\'' -> sb.append("&apos;")
                ch == '\t' || ch == '\n' || ch == '\r' -> sb.append(ch)
                ch.code < 0x20 || ch.code == 0xFFFE || ch.code == 0xFFFF -> Unit // يُحذف
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun xmlHeader(): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" + "\n"

    private const val ZIP_EPOCH_MILLIS: Long = 315_532_800_000L // 1980-01-01
}
