package com.rasd.assistant.importer

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * قارئ XLSX أوفلاين بلا أي مكتبة خارجية: حزمة ZIP عبر java.util.zip
 * وتحليل XML نصي آمن ([XmlLite]) يصلح لاختبارات JVM، فلا اعتماد على
 * android.util.Xml ولا على محلل خارجي.
 *
 * المدعوم: workbook وعلاقاته لاختيار الورقة بالاسم، sharedStrings
 * (ومنها النص الغني متعدد المقاطع)، inlineStr، خلايا رقمية ونصية
 * ومنطقية وخطأ، قيم الصيغ المحسوبة المخزنة، خلايا متفرقة بمرجعها
 * (B3...)، ودمج أفقي في صفوف العناوين الأولى.
 *
 * حدود مقصودة: لا تنسيقات/أنماط (خلية التاريخ تظهر رقمًا تسلسليًا)،
 * لا إعادة حساب صيغ (القيمة المخزنة فقط)، لا صور/رسوم/ماكرو،
 * وحدود حجم صارمة ضد ملفات تالفة أو مضغوطة بشكل خبيث.
 */
internal object XlsxTableReader {

    private const val MAX_ZIP_ENTRIES = 512
    private const val MAX_ENTRY_BYTES = 16 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 32 * 1024 * 1024
    private const val MERGE_FILL_MAX_ROW = 10

    private data class SheetRef(val name: String, val relId: String?, val hidden: Boolean)

    fun read(bytes: ByteArray, options: ImportOptions): RawTable {
        val entries = unzipNeededEntries(bytes)
        val sheets = parseWorkbookSheets(entries["xl/workbook.xml"])
        val rels = parseWorkbookRels(entries["xl/_rels/workbook.xml.rels"])

        val selected = selectSheet(sheets, options.sheetName)
        val sheetPath = resolveSheetPath(selected, rels, entries)
            ?: throw ImportReadException(
                ImportIssueCode.CORRUPT_FILE,
                "ملف Excel تالف: لم يُعثر على بيانات الورقة داخل الحزمة."
            )
        val sheetXml = entries[sheetPath]
            ?: throw ImportReadException(
                ImportIssueCode.CORRUPT_FILE,
                "ملف Excel تالف: ملف الورقة «$sheetPath» مفقود من الحزمة."
            )
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) }
            ?: emptyList()

        val parsed = parseSheet(sheetXml, sharedStrings, options)
        val warnings = mutableListOf<ImportIssue>()
        if (parsed.formulasWithoutValue > 0) {
            warnings += ImportIssue(
                code = ImportIssueCode.FORMULA_WITHOUT_CACHED_VALUE,
                severity = ImportIssueSeverity.WARNING,
                messageAr = "يوجد ${parsed.formulasWithoutValue} خلية بصيغة بلا قيمة " +
                    "محسوبة مخزنة في الملف؛ اعتُبرت فارغة. افتح الملف في Excel " +
                    "واحفظه من جديد لتُحسب قيمها."
            )
        }
        return RawTable(
            rows = parsed.rows,
            sheetName = selected?.name,
            sheetNames = sheets.map { it.name },
            warnings = warnings
        )
    }

    // ---------- ZIP ----------

    /**
     * قراءة مداخل الحزمة اللازمة فقط (workbook/rels/sharedStrings/الأوراق)
     * بحدود حجم لكل مدخل وللمجموع، وتجاهل الباقي دون فكّه.
     */
    private fun unzipNeededEntries(bytes: ByteArray): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        var total = 0
        var scanned = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    scanned++
                    if (scanned > MAX_ZIP_ENTRIES) {
                        throw ImportReadException(
                            ImportIssueCode.CORRUPT_FILE,
                            "ملف Excel غير مقبول: عدد ملفات الحزمة الداخلية كبير جدًا."
                        )
                    }
                    val path = entry.name.trimStart('/').removePrefix("./")
                    if (!entry.isDirectory && isNeededEntry(path)) {
                        val data = readEntryCapped(zip, path)
                        total += data.size
                        if (total > MAX_TOTAL_BYTES) {
                            throw ImportReadException(
                                ImportIssueCode.CORRUPT_FILE,
                                "ملف Excel كبير جدًا بعد فك الضغط؛ قسّمه أو احفظه CSV."
                            )
                        }
                        result[path] = data
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: ImportReadException) {
            throw e
        } catch (e: Exception) {
            throw ImportReadException(
                ImportIssueCode.CORRUPT_FILE,
                "تعذّرت قراءة ملف Excel: الحزمة تالفة أو ليست XLSX صالحًا."
            )
        }
        if (result.isEmpty()) {
            throw ImportReadException(
                ImportIssueCode.CORRUPT_FILE,
                "الملف ليس مصنف Excel (XLSX) صالحًا: لا توجد أوراق داخله."
            )
        }
        return result
    }

    private fun isNeededEntry(path: String): Boolean =
        path == "xl/workbook.xml" ||
            path == "xl/_rels/workbook.xml.rels" ||
            path == "xl/sharedStrings.xml" ||
            (path.startsWith("xl/worksheets/") && path.endsWith(".xml"))

    private fun readEntryCapped(zip: ZipInputStream, path: String): ByteArray {
        val buffer = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val read = zip.read(buffer)
            if (read < 0) break
            if (out.size() + read > MAX_ENTRY_BYTES) {
                throw ImportReadException(
                    ImportIssueCode.CORRUPT_FILE,
                    "ملف Excel كبير جدًا: الجزء «$path» يتجاوز حد القراءة الآمن."
                )
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    // ---------- workbook / rels ----------

    private fun parseWorkbookSheets(workbookXml: ByteArray?): List<SheetRef> {
        if (workbookXml == null) return emptyList()
        val root = XmlLite.parse(String(workbookXml, Charsets.UTF_8))
        return root.descendants("sheet").map { sheet ->
            SheetRef(
                name = sheet.attrs["name"] ?: "",
                relId = sheet.attrs["id"],
                hidden = sheet.attrs["state"]?.let { it != "visible" } ?: false
            )
        }
    }

    private fun parseWorkbookRels(relsXml: ByteArray?): Map<String, String> {
        if (relsXml == null) return emptyMap()
        val root = XmlLite.parse(String(relsXml, Charsets.UTF_8))
        val map = mutableMapOf<String, String>()
        for (rel in root.descendants("Relationship")) {
            val id = rel.attrs["Id"] ?: continue
            val target = rel.attrs["Target"] ?: continue
            if (rel.attrs["TargetMode"] == "External") continue
            map[id] = target
        }
        return map
    }

    private fun selectSheet(sheets: List<SheetRef>, requestedName: String?): SheetRef? {
        if (sheets.isEmpty()) return null
        if (requestedName != null) {
            return sheets.firstOrNull { it.name == requestedName }
                ?: throw ImportReadException(
                    ImportIssueCode.SHEET_NOT_FOUND,
                    "الورقة «$requestedName» غير موجودة. الأوراق المتاحة: " +
                        sheets.joinToString("، ") { it.name }
                )
        }
        return sheets.firstOrNull { !it.hidden } ?: sheets.first()
    }

    private fun resolveSheetPath(
        sheet: SheetRef?,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>
    ): String? {
        val target = sheet?.relId?.let { rels[it] }
        if (target != null) {
            val normalized = normalizeEntryPath(target)
            if (normalized in entries) return normalized
        }
        // تراجع: الورقة الأولى بالاسم القياسي ثم أي ورقة موجودة.
        if ("xl/worksheets/sheet1.xml" in entries) return "xl/worksheets/sheet1.xml"
        return entries.keys
            .filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
            .sorted()
            .firstOrNull()
    }

    /** تحويل هدف علاقة (worksheets/sheet1.xml أو /xl/...) إلى مسار داخل الحزمة. */
    private fun normalizeEntryPath(target: String): String {
        val raw = if (target.startsWith("/")) target.trimStart('/') else "xl/$target"
        val parts = mutableListOf<String>()
        for (part in raw.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += part
            }
        }
        return parts.joinToString("/")
    }

    // ---------- sharedStrings / sheet ----------

    private fun parseSharedStrings(xml: ByteArray): List<String> {
        val root = XmlLite.parse(String(xml, Charsets.UTF_8))
        return root.children
            .filter { it.name == "si" }
            .map { si -> collectText(si) }
    }

    /** جمع نصوص <t> المتداخلة (نص غني) مع استبعاد النطق الصوتي <rPh>. */
    private fun collectText(node: XmlLite.Node): String {
        val sb = StringBuilder()
        fun walk(current: XmlLite.Node) {
            if (current.name == "rPh") return
            if (current.name == "t") {
                sb.append(current.text)
                return
            }
            current.children.forEach(::walk)
        }
        walk(node)
        return sb.toString()
    }

    private data class ParsedSheet(val rows: List<RawRow>, val formulasWithoutValue: Int)

    private fun parseSheet(
        sheetXml: ByteArray,
        sharedStrings: List<String>,
        options: ImportOptions
    ): ParsedSheet {
        val root = XmlLite.parse(String(sheetXml, Charsets.UTF_8))
        val sheetData = root.descendants("sheetData").firstOrNull()
            ?: return ParsedSheet(emptyList(), 0)

        // شبكة متفرقة: رقم صف ← (عمود ← نص).
        val grid = sortedMapOf<Int, MutableMap<Int, String>>()
        var formulasWithoutValue = 0
        var previousRowNumber = 0

        for (rowNode in sheetData.children.filter { it.name == "row" }) {
            val rowNumber = rowNode.attrs["r"]?.toIntOrNull() ?: (previousRowNumber + 1)
            previousRowNumber = rowNumber
            if (rowNumber > options.maxDataRows + CsvTableReader.MAX_HEADER_SCAN_ROWS + 2) {
                continue
            }
            val cells = grid.getOrPut(rowNumber) { mutableMapOf() }
            var previousColumn = -1
            for (cellNode in rowNode.children.filter { it.name == "c" }) {
                val column = cellNode.attrs["r"]?.let { columnIndexOf(it) }
                    ?: (previousColumn + 1)
                previousColumn = column
                if (column < 0 || column >= options.maxColumns) continue
                val value = cellValue(cellNode, sharedStrings)
                if (value == null) {
                    // صيغة بلا قيمة محسوبة مخزنة.
                    formulasWithoutValue++
                    continue
                }
                if (value.isNotEmpty()) cells[column] = value
            }
        }

        applyHorizontalMergeFill(root, grid, options.maxColumns)

        val rows = grid.entries.map { (number, cells) ->
            val width = (cells.keys.maxOrNull() ?: -1) + 1
            RawRow(
                number = number,
                cells = List(width) { index ->
                    (cells[index] ?: "").trim { it.isWhitespace() || it == '\u00A0' }
                }
            )
        }
        return ParsedSheet(rows, formulasWithoutValue)
    }

    /** قيمة خلية نصًا، أو null لصيغة بلا قيمة مخزنة. */
    private fun cellValue(cell: XmlLite.Node, sharedStrings: List<String>): String? {
        val type = cell.attrs["t"]
        val valueNode = cell.children.firstOrNull { it.name == "v" }
        val hasFormula = cell.children.any { it.name == "f" }
        return when (type) {
            "s" -> {
                val index = valueNode?.text?.toString()?.trim()?.toIntOrNull()
                index?.let { sharedStrings.getOrNull(it) } ?: ""
            }
            "inlineStr" -> cell.children.firstOrNull { it.name == "is" }
                ?.let { collectText(it) } ?: ""
            "b" -> when (valueNode?.text?.toString()?.trim()) {
                "1", "true" -> "TRUE"
                "0", "false" -> "FALSE"
                else -> valueNode?.text?.toString() ?: ""
            }
            // str: نتيجة صيغة نصية، e: كود خطأ، d: تاريخ ISO، وبلا نوع: رقم.
            else -> when {
                valueNode != null -> valueNode.text.toString().trim()
                hasFormula -> null
                else -> ""
            }
        }
    }

    /**
     * ملء الدمج الأفقي في صفوف العناوين الأولى فقط: عنوان «الأسبوع
     * الأول» المدمج فوق خاناته الأربع يصل لكل خانة. لا ملء رأسيًا
     * ولا في صفوف البيانات حتى لا تتكرر درجات أو أسماء صامتًا.
     */
    private fun applyHorizontalMergeFill(
        root: XmlLite.Node,
        grid: MutableMap<Int, MutableMap<Int, String>>,
        maxColumns: Int
    ) {
        for (merge in root.descendants("mergeCell")) {
            val ref = merge.attrs["ref"] ?: continue
            val parts = ref.split(':')
            if (parts.size != 2) continue
            val startRow = rowNumberOf(parts[0]) ?: continue
            val endRow = rowNumberOf(parts[1]) ?: continue
            if (startRow != endRow || startRow > MERGE_FILL_MAX_ROW) continue
            val startColumn = columnIndexOf(parts[0]) ?: continue
            val endColumn = columnIndexOf(parts[1]) ?: continue
            val row = grid[startRow] ?: continue
            val value = row[startColumn]?.takeIf { it.isNotEmpty() } ?: continue
            for (column in startColumn..minOf(endColumn, maxColumns - 1)) {
                if (row[column].isNullOrEmpty()) row[column] = value
            }
        }
    }

    /** عمود مرجع خلية (A=0، B=1، AA=26) أو null إن لم يكن مرجعًا. */
    private fun columnIndexOf(cellRef: String): Int? {
        var index = 0
        var seenLetter = false
        for (c in cellRef) {
            when {
                c in 'A'..'Z' -> {
                    index = index * 26 + (c - 'A' + 1)
                    seenLetter = true
                }
                c in 'a'..'z' -> {
                    index = index * 26 + (c - 'a' + 1)
                    seenLetter = true
                }
                else -> break
            }
        }
        return if (seenLetter) index - 1 else null
    }

    private fun rowNumberOf(cellRef: String): Int? =
        cellRef.dropWhile { it.isLetter() || it == '$' }.toIntOrNull()
}

/**
 * محلل XML نصي صغير وآمن لغرض XLSX فقط:
 * - أسماء محلية بلا بادئة namespace، سمات بعلامتي اقتباس، CDATA،
 *   تعليقات وتعليمات معالجة تُتخطى، وكيانات XML القياسية والرقمية.
 * - لا كيانات خارجية أبدًا (لا XXE): DOCTYPE يُتخطى ولا يُوسَّع.
 * - حدود عمق وعدد عقد ضد ملفات مصممة للإنهاك، وبناء تكراري بلا
 *   استدعاء ذاتي عميق.
 * ليس محلل XML عامًا: لا تحقق من DTD ولا namespaces دلاليًا.
 */
internal object XmlLite {

    class Node(
        val name: String,
        val attrs: Map<String, String>,
        val children: MutableList<Node> = mutableListOf(),
        val text: StringBuilder = StringBuilder()
    ) {
        /** كل العقد الفرعية بهذا الاسم المحلي، بترتيب الظهور. */
        fun descendants(localName: String): List<Node> {
            val result = mutableListOf<Node>()
            val stack = ArrayDeque<Node>()
            stack.addAll(children.asReversed())
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                if (node.name == localName) result += node
                stack.addAll(node.children.asReversed())
            }
            return result
        }
    }

    private const val MAX_DEPTH = 64
    private const val MAX_NODES = 1_000_000

    fun parse(xml: String): Node {
        val root = Node("#root", emptyMap())
        val stack = ArrayDeque<Node>()
        stack.addLast(root)
        var nodeCount = 0
        var i = 0
        val length = xml.length

        fun corrupt(): Nothing = throw ImportReadException(
            ImportIssueCode.CORRUPT_FILE,
            "ملف Excel تالف: بنية XML الداخلية غير سليمة."
        )

        while (i < length) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) {
                stack.last().text.append(decodeEntities(xml.substring(i)))
                break
            }
            if (lt > i) {
                stack.last().text.append(decodeEntities(xml.substring(i, lt)))
            }
            when {
                xml.startsWith("<!--", lt) -> {
                    val end = xml.indexOf("-->", lt + 4)
                    if (end < 0) corrupt()
                    i = end + 3
                }
                xml.startsWith("<![CDATA[", lt) -> {
                    val end = xml.indexOf("]]>", lt + 9)
                    if (end < 0) corrupt()
                    stack.last().text.append(xml.substring(lt + 9, end))
                    i = end + 3
                }
                xml.startsWith("<?", lt) -> {
                    val end = xml.indexOf("?>", lt + 2)
                    if (end < 0) corrupt()
                    i = end + 2
                }
                xml.startsWith("<!", lt) -> {
                    // DOCTYPE وأمثاله: تخطٍّ مع مراعاة قوس المجموعة الداخلية.
                    var j = lt + 2
                    var bracketDepth = 0
                    while (j < length) {
                        when (xml[j]) {
                            '[' -> bracketDepth++
                            ']' -> if (bracketDepth > 0) bracketDepth--
                            '>' -> if (bracketDepth == 0) break
                        }
                        j++
                    }
                    if (j >= length) corrupt()
                    i = j + 1
                }
                xml.startsWith("</", lt) -> {
                    val end = xml.indexOf('>', lt + 2)
                    if (end < 0) corrupt()
                    val name = localName(xml.substring(lt + 2, end).trim())
                    if (stack.size <= 1 || stack.last().name != name) corrupt()
                    stack.removeLast()
                    i = end + 1
                }
                else -> {
                    val end = findTagEnd(xml, lt) ?: corrupt()
                    var inside = xml.substring(lt + 1, end).trim()
                    val selfClosing = inside.endsWith("/")
                    if (selfClosing) inside = inside.dropLast(1).trim()
                    if (inside.isEmpty()) corrupt()
                    val nameEnd = inside.indexOfFirst { it.isWhitespace() }
                    val rawName = if (nameEnd < 0) inside else inside.substring(0, nameEnd)
                    val attrs = if (nameEnd < 0) {
                        emptyMap()
                    } else {
                        parseAttrs(inside.substring(nameEnd + 1))
                    }
                    nodeCount++
                    if (nodeCount > MAX_NODES) corrupt()
                    val node = Node(localName(rawName), attrs)
                    stack.last().children += node
                    if (!selfClosing) {
                        if (stack.size > MAX_DEPTH) corrupt()
                        stack.addLast(node)
                    }
                    i = end + 1
                }
            }
        }
        if (stack.size != 1) corrupt()
        return root.children.firstOrNull() ?: corrupt()
    }

    /** نهاية وسم الفتح مع تجاهل '>' داخل قيم السمات المقتبسة. */
    private fun findTagEnd(xml: String, start: Int): Int? {
        var quote: Char? = null
        var i = start + 1
        while (i < xml.length) {
            val c = xml[i]
            when {
                quote != null -> if (c == quote) quote = null
                c == '"' || c == '\'' -> quote = c
                c == '>' -> return i
            }
            i++
        }
        return null
    }

    private fun parseAttrs(text: String): Map<String, String> {
        val attrs = mutableMapOf<String, String>()
        var i = 0
        while (i < text.length) {
            while (i < text.length && text[i].isWhitespace()) i++
            if (i >= text.length) break
            val nameStart = i
            while (i < text.length && !text[i].isWhitespace() && text[i] != '=') i++
            val rawName = text.substring(nameStart, i)
            while (i < text.length && text[i].isWhitespace()) i++
            var value = ""
            if (i < text.length && text[i] == '=') {
                i++
                while (i < text.length && text[i].isWhitespace()) i++
                if (i < text.length && (text[i] == '"' || text[i] == '\'')) {
                    val quote = text[i]
                    val valueStart = ++i
                    while (i < text.length && text[i] != quote) i++
                    value = text.substring(valueStart, i)
                    if (i < text.length) i++
                } else {
                    val valueStart = i
                    while (i < text.length && !text[i].isWhitespace()) i++
                    value = text.substring(valueStart, i)
                }
            }
            if (rawName.isNotEmpty()) {
                attrs[localName(rawName)] = decodeEntities(value)
            }
        }
        return attrs
    }

    private fun localName(raw: String): String = raw.substringAfterLast(':')

    /** فك كيانات XML القياسية والرقمية؛ المجهول يبقى حرفيًا بلا توسعة. */
    private fun decodeEntities(text: String): String {
        if (!text.contains('&')) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '&') {
                sb.append(c)
                i++
                continue
            }
            val semi = text.indexOf(';', i + 1)
            if (semi < 0 || semi - i > 12) {
                sb.append(c)
                i++
                continue
            }
            val entity = text.substring(i + 1, semi)
            val decoded: String? = when (entity) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> decodeNumericEntity(entity)
            }
            if (decoded == null) {
                sb.append(text, i, semi + 1)
            } else {
                sb.append(decoded)
            }
            i = semi + 1
        }
        return sb.toString()
    }

    private fun decodeNumericEntity(entity: String): String? {
        val codePoint = when {
            entity.startsWith("#x") || entity.startsWith("#X") ->
                entity.drop(2).toIntOrNull(16)
            entity.startsWith("#") -> entity.drop(1).toIntOrNull()
            else -> null
        } ?: return null
        if (codePoint !in 0..0x10FFFF) return null
        return String(Character.toChars(codePoint))
    }
}
