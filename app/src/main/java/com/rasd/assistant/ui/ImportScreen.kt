package com.rasd.assistant.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rasd.assistant.domain.GradeComponent
import com.rasd.assistant.domain.formatGrade
import com.rasd.assistant.importer.DetectedColumn
import com.rasd.assistant.importer.ImportColumnKind
import com.rasd.assistant.importer.ImportIssue
import com.rasd.assistant.importer.ImportIssueSeverity
import com.rasd.assistant.importer.ImportPreview
import com.rasd.assistant.importer.ImportRow
import com.rasd.assistant.importer.NameImportMatch
import com.rasd.assistant.importer.WeekGrades
import kotlin.math.abs

/**
 * استيراد أسماء ودرجات من Excel/CSV عبر SAF: اختيار ملف، معاينة
 * صفوف وأخطاء بالعربي، ثم تأكيد صريح قبل أي حفظ. المطابقة بالموجود
 * تامة أو مطبّعة فقط؛ الغامض وذو الأخطاء يُتخطى ويُبلَّغ، بلا تخمين.
 * الحفظ نفسه في RasdViewModel.confirmImportSave بعد حوار التأكيد.
 */
@Composable
fun ImportScreen(state: UiState, viewModel: RasdViewModel) {
    val importState = state.importState
    val preview = importState.preview
    var confirmingSave by remember { mutableStateOf(false) }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.onImportFilePicked(uri)
    }
    val anyFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.onImportFilePicked(uri)
    }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "استيراد من ملف Excel أو CSV",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                "للفصل الحالي: ${state.selectedClass?.name ?: "—"} " +
                    "(${state.students.size} طالب موجود). اختار ملف فيه " +
                    "عمود اسم، ولو فيه أعمدة تقييم/واجب/مواظبة/مجموع " +
                    "هتتقرأ كخانات أسبوع. هتشوف معاينة كاملة الأول، " +
                    "ومفيش أي حفظ قبل تأكيدك الصريح.",
                style = MaterialTheme.typography.bodyLarge
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(
                    "اختيار ملف CSV أو XLSX",
                    enabled = !importState.busy
                ) {
                    fileLauncher.launch(
                        arrayOf(
                            "text/csv",
                            "text/comma-separated-values",
                            "text/plain",
                            "application/vnd.openxmlformats-officedocument" +
                                ".spreadsheetml.sheet",
                            "application/vnd.ms-excel"
                        )
                    )
                }
                BigOutlinedButton(
                    "الملف مش ظاهر؟ اختيار أي ملف",
                    enabled = !importState.busy
                ) {
                    anyFileLauncher.launch(arrayOf("*/*"))
                }
                if (preview != null || importState.error != null) {
                    BigOutlinedButton("إلغاء المعاينة واختيار ملف تاني") {
                        viewModel.clearImport()
                    }
                }
            }
        }

        item {
            SectionTitle("أسبوع البداية لأعمدة الدرجات بلا رقم أسبوع")
            Text(
                "لو أعمدة الدرجات في الملف مكتوب عليها رقم الأسبوع، " +
                    "الاختيار ده مش هيأثر. تغييره يعيد تحليل نفس الملف.",
                style = MaterialTheme.typography.bodyMedium
            )
            state.allowedWeeks.chunked(4).forEach { rowWeeks ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowWeeks.forEach { week ->
                        FilterChip(
                            selected = week ==
                                (importState.defaultWeek ?: state.currentWeek),
                            onClick = { viewModel.reparseImport(defaultWeek = week) },
                            enabled = !importState.busy,
                            label = {
                                Text(
                                    "أسبوع $week",
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        if (importState.busy) {
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        "بيقرأ الملف ويجهز المعاينة…",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }

        importState.error?.let { error ->
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Text(
                        error,
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }

        if (preview != null) {
            item { ImportSummaryCard(state, preview) }

            if (preview.sheetNames.size > 1) {
                item {
                    SectionTitle("ورقة Excel")
                    preview.sheetNames.chunked(3).forEach { rowSheets ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowSheets.forEach { sheet ->
                                FilterChip(
                                    selected = sheet == preview.sheetName,
                                    onClick = {
                                        viewModel.reparseImport(sheetName = sheet)
                                    },
                                    enabled = !importState.busy,
                                    label = {
                                        Text(
                                            sheet,
                                            modifier = Modifier.padding(
                                                vertical = 8.dp
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            if (preview.fileIssues.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "ملاحظات على الملف",
                                style = MaterialTheme.typography.titleMedium
                            )
                            preview.fileIssues.forEach { issue ->
                                IssueText(issue)
                            }
                        }
                    }
                }
            }

            item {
                BigButton(
                    "حفظ ${preview.readyRows.size} صف جاهز بعد التأكيد",
                    enabled = preview.isUsable &&
                        preview.readyRows.isNotEmpty() &&
                        !importState.busy &&
                        importState.report == null
                ) {
                    confirmingSave = true
                }
                Text(
                    "الصفوف الغامضة أو اللي فيها أخطاء هتتخطى وتظهر في " +
                        "تقرير النتيجة. الخانات الموجودة في الملف تستبدل " +
                        "الحالية لنفس الطالب والأسبوع، والخانة الفارغة في " +
                        "الملف لا تمسح الموجودة، والمجموع وحده يستبدل " +
                        "الخانات، والغياب يستبدل الدرجة.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            items(preview.rows, key = { it.sourceRowNumber }) { row ->
                ImportRowCard(state, row)
            }
        }

        importState.report?.let { report ->
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                ) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "تقرير نتيجة الاستيراد",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            "طلاب جدد: ${report.newStudents} • " +
                                "طلاب موجودون مطابقون: " +
                                "${report.matchedStudents} • " +
                                "أسابيع درجات اتحفظت: ${report.gradeWeeksSaved} • " +
                                "متخطي: ${report.skipped.size}",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        report.skipped.forEach { line ->
                            Text("اتخطى: $line", style = MaterialTheme.typography.bodyMedium)
                        }
                        report.notes.forEach { line ->
                            Text(
                                "ملاحظة: $line",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        Text(
                            "لإعادة الاستيراد بعد إصلاح الملف أو إضافة " +
                                "أسبوع مسموح: امسح المعاينة واختار الملف " +
                                "تاني؛ الأسماء اللي اتحفظت هتتطابق مع " +
                                "الموجود ومش هتتكرر.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        BigOutlinedButton("استيراد ملف تاني") {
                            viewModel.clearImport()
                        }
                    }
                }
            }
        }
    }

    if (confirmingSave && preview != null) {
        AlertDialog(
            onDismissRequest = { confirmingSave = false },
            title = { Text("تأكيد حفظ الاستيراد؟") },
            text = {
                Text(
                    "هيتحفظ في فصل «${state.selectedClass?.name ?: "الحالي"}»: " +
                        "${preview.readyRows.count {
                            it.match is NameImportMatch.NewStudent
                        }} اسم جديد ودرجات ${preview.readyRows.size} صف جاهز، " +
                        "منهم ${preview.readyRows.count {
                            it.match is NameImportMatch.Exact ||
                                it.match is NameImportMatch.Normalized
                        }} مطابق لطلاب موجودين. " +
                        "${preview.reviewRows.size} صف غامض و" +
                        "${preview.errorRows.size} صف فيه أخطاء هيتخطوا " +
                        "ويُبلَّغوا في التقرير، بلا أي تخمين.\n\n" +
                        "الخانات في الملف تستبدل الحالية لنفس الطالب " +
                        "والأسبوع، والفارغ لا يمسح الموجود، والمجموع وحده " +
                        "يستبدل الخانات، والغياب يستبدل الدرجة. " +
                        "مفيش حاجة اتحفظت لسه."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingSave = false
                    viewModel.confirmImportSave()
                }) { Text("أيوه، احفظ الاستيراد") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingSave = false }) {
                    Text("لأ، إلغاء")
                }
            }
        )
    }
}

@Composable
private fun ImportSummaryCard(state: UiState, preview: ImportPreview) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("معاينة الملف", style = MaterialTheme.typography.titleMedium)
            Text(
                listOfNotNull(
                    preview.fileName?.let { "الملف: $it" },
                    preview.format?.let { "الصيغة: $it" },
                    preview.sheetName?.let { "الورقة: $it" },
                    preview.encodingName?.let { "الترميز: $it" },
                    preview.headerRowNumber?.let { "صف العناوين: $it" }
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                "صفوف: ${preview.rows.size} • جاهز للحفظ: " +
                    "${preview.readyRows.size} • جديد: ${preview.newStudentCount} • " +
                    "مطابق لموجود: ${preview.matchedCount} • غامض: " +
                    "${preview.reviewRows.size} • فيه أخطاء: " +
                    "${preview.errorRows.size} • صفوف متخطاة في القراءة: " +
                    "${preview.skippedRowCount}",
                style = MaterialTheme.typography.bodyLarge
            )
            if (preview.detectedWeeks.isNotEmpty()) {
                Text(
                    "أسابيع الدرجات المكشوفة: " +
                        preview.detectedWeeks.joinToString("، "),
                    style = MaterialTheme.typography.bodyMedium
                )
                val notAllowed = preview.detectedWeeks
                    .filter { it !in state.allowedWeeks }
                if (notAllowed.isNotEmpty()) {
                    Text(
                        "تنبيه: أسابيع ${notAllowed.joinToString("، ")} مش من " +
                            "الأسابيع المسموحة (${state.allowedWeeks.joinToString("، ")})؛ " +
                            "درجاتها هتتخطى وتُبلَّغ، أو ضيفها من الإعدادات الأول.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            if (preview.columns.isNotEmpty()) {
                Text(
                    "الأعمدة المكشوفة:",
                    style = MaterialTheme.typography.titleSmall
                )
                preview.columns.forEach { column ->
                    Text(
                        "• ${columnLabel(column)}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            if (!preview.isUsable) {
                Text(
                    "الملف ده مش قابل للحفظ بصورته الحالية؛ راجع الأخطاء تحت " +
                        "واختار ملف/ورقة تانية.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

private fun columnLabel(column: DetectedColumn): String {
    val kind = when (column.kind) {
        ImportColumnKind.SEAT_NUMBER -> "رقم الجلوس"
        ImportColumnKind.NAME -> "الاسم"
        ImportColumnKind.WEEK_ASSESSMENT -> "تقييم أسبوعي"
        ImportColumnKind.WEEK_HOMEWORK -> "كراس واجب"
        ImportColumnKind.WEEK_ATTENDANCE -> "مواظبة وسلوك"
        ImportColumnKind.WEEK_TOTAL -> "مجموع الأسبوع"
        ImportColumnKind.IGNORED -> "يُتجاهل"
    }
    val week = column.week?.let { " (أسبوع $it)" } ?: ""
    val header = column.header.takeIf { it.isNotBlank() }
        ?.let { " — «$it»" } ?: ""
    return "$kind$week$header"
}

@Composable
private fun ImportRowCard(state: UiState, row: ImportRow) {
    val inactiveIds = state.inactiveStudents.map { it.id }.toSet()
    val matchText = when (val match = row.match) {
        is NameImportMatch.Exact ->
            if (match.studentId in inactiveIds) {
                "موجود لكن محذوف من الكشف النشط — هيتخطى"
            } else {
                "موجود: ${match.existingName}"
            }
        is NameImportMatch.Normalized ->
            if (match.studentId in inactiveIds) {
                "موجود بعد التطبيع لكن محذوف من الكشف — هيتخطى"
            } else {
                "موجود بعد التطبيع: ${match.existingName}"
            }
        is NameImportMatch.Ambiguous ->
            "غامض بين: " + match.candidates.joinToString("، ") {
                it.name + (it.seatNumber?.let { seat -> " (جلوس $seat)" } ?: "")
            } + " — هيتخطى بلا تخمين"
        NameImportMatch.NewStudent -> "طالب جديد"
    }
    Card(
        Modifier.fillMaxWidth(),
        colors = if (row.isReady) {
            CardDefaults.cardColors()
        } else {
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "صف ${row.sourceRowNumber}" +
                    (row.seatNumber?.let { " • جلوس $it" } ?: "") +
                    " • ${row.name}",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                (if (row.isReady) "جاهز للحفظ • " else "هيتخطى • ") + matchText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            row.weeks.filter { it.hasAnyValue }.forEach { weekGrades ->
                Text(
                    weekGradesText(weekGrades),
                    style = MaterialTheme.typography.bodyMedium
                )
                halfStepWarning(weekGrades)?.let { warning ->
                    Text(
                        warning,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            row.issues.forEach { issue -> IssueText(issue) }
        }
    }
}

private fun weekGradesText(weekGrades: WeekGrades): String {
    if (weekGrades.absent) return "أسبوع ${weekGrades.week}: غائب (غ)"
    val parts = mutableListOf<String>()
    weekGrades.assessment?.let {
        parts += "تقييم ${formatGrade(it)}/20"
    }
    weekGrades.homework?.let {
        parts += "واجب ${formatGrade(it)}/10"
    }
    weekGrades.attendance?.let {
        parts += "مواظبة ${formatGrade(it)}/10"
    }
    weekGrades.total?.let {
        parts += "مجموع مكتوب ${formatGrade(it)}/40"
    }
    val sum = weekGrades.componentSum
    if (sum != null && weekGrades.total == null) {
        parts += "مجموع الخانات ${formatGrade(sum)}/40"
    }
    return "أسبوع ${weekGrades.week}: " + parts.joinToString(" • ")
}

/**
 * المستورد يتحقق من الحدود لا خطوة النص؛ القيمة غير النصية تُرفض عند
 * الحفظ بلا قصّ، فننبّه عليها في المعاينة قبل التأكيد.
 */
private fun halfStepWarning(weekGrades: WeekGrades): String? {
    val values = listOfNotNull(
        weekGrades.assessment?.let {
            GradeComponent.ASSESSMENT.shortName to it
        },
        weekGrades.homework?.let { GradeComponent.HOMEWORK.shortName to it },
        weekGrades.attendance?.let {
            GradeComponent.ATTENDANCE.shortName to it
        },
        weekGrades.total?.let { "المجموع" to it }
    )
    val invalid = values.filter { (_, value) ->
        abs(value * 2 - Math.round(value * 2)) > 1e-9
    }
    if (invalid.isEmpty()) return null
    return "تنبيه: " + invalid.joinToString("، ") { (label, value) ->
        "$label ${formatGrade(value)}"
    } + " مش بخطوة نص؛ الأسبوع ده هيتخطى عند الحفظ بلا تقريب."
}

@Composable
private fun IssueText(issue: ImportIssue) {
    val isError = issue.severity == ImportIssueSeverity.ERROR
    Text(
        (if (isError) "خطأ: " else "تنبيه: ") + issue.messageAr,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier.heightIn(min = 20.dp)
    )
}
