package com.rasd.assistant.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.GradeValidation
import com.rasd.assistant.domain.Student
import com.rasd.assistant.domain.formatGrade
import com.rasd.assistant.domain.validateGrade

/**
 * جدول درجات يدوي: طلاب × الأسابيع المسموحة + المتوسط (÷المقسوم
 * الفعلي: يدوي مستقل أو عدد الأسابيع تلقائيًا، وبطريقة تقريب العرض).
 * الغياب مميز بلون ورمز «غ»، وغير المرصود «—»، والمتوسط المعدّل
 * يدويًا بلون مختلف وشارة. الضغط على خانة درجة يفتح تعديلًا يمر
 * بنفس تأكيد أيوه/لأ قبل الحفظ، والضغط على خانة المتوسط يفتح
 * حوار تعديله يدويًا/إلغاء التعديل اليدوي.
 */
@Composable
fun GradesGridScreen(state: UiState, viewModel: RasdViewModel) {
    var editingCell by remember { mutableStateOf<Pair<Student, Int>?>(null) }
    var editingAverage by remember { mutableStateOf<Student?>(null) }
    val horizontalScroll = rememberScrollState()

    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "جدول درجات ${state.selectedClass?.name ?: "الفصل"}",
            style = MaterialTheme.typography.headlineMedium
        )
        Text(
            "النهاية العظمى ${formatAverage(state.maxScore)} • غ = غائب • — = غير مرصود • " +
                "المتوسط ÷${state.effectiveDivisor}" +
                (if (state.divisorOverride != null) " (مقسوم يدوي)" else " (عدد الأسابيع)") +
                " • اضغط خانة درجة لتعديلها، وخانة المتوسط لتعديله يدويًا. " +
                "اسحب الجدول أفقيًا لباقي الأسابيع.",
            style = MaterialTheme.typography.bodyMedium
        )

        state.pendingAction?.let { pending ->
            ConfirmationBar(
                pending = pending,
                onConfirm = viewModel::confirmPending,
                onReject = viewModel::rejectPending
            )
        }

        if (state.students.isEmpty()) {
            EmptyMessage("مفيش طلاب في الفصل ده. ضيفهم من قائمة الطلاب الأول.")
            return@Column
        }

        Column(Modifier.horizontalScroll(horizontalScroll)) {
            // رأس الجدول
            Row {
                HeaderCell("الطالب", width = 190)
                state.allowedWeeks.forEach { week ->
                    HeaderCell(
                        if (week == state.currentWeek) "أ$week ●" else "أ$week",
                        width = 64
                    )
                }
                HeaderCell("المتوسط ÷${state.effectiveDivisor}", width = 104)
            }
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(state.students, key = { _, s -> s.id }) { index, student ->
                    val avg = state.computedAverageOf(student.id)
                    val override = state.averageOverrideOf(student.id)
                    Row {
                        Box(
                            Modifier
                                .width(190.dp)
                                .heightIn(min = 56.dp)
                                .border(0.5.dp, MaterialTheme.colorScheme.outline)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                "${index + 1}. ${student.name}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        state.allowedWeeks.forEach { week ->
                            GradeCell(
                                gradeState = state.gradeOf(student.id, week),
                                isCurrentWeek = week == state.currentWeek,
                                onClick = { editingCell = student to week }
                            )
                        }
                        Box(
                            Modifier
                                .width(104.dp)
                                .heightIn(min = 56.dp)
                                .background(
                                    if (override != null) {
                                        MaterialTheme.colorScheme.tertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.primaryContainer
                                    }
                                )
                                .border(0.5.dp, MaterialTheme.colorScheme.outline)
                                .clickable { editingAverage = student }
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    formatAverageDisplay(
                                        avg.average, state.averageRounding, override
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (override != null) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    fontWeight = if (override != null) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    }
                                )
                                if (override != null) ManualAverageBadge()
                            }
                        }
                    }
                }
            }
        }
    }

    editingAverage?.let { student ->
        AverageOverrideDialog(
            student = student,
            computedAverage = state.computedAverageOf(student.id).average,
            divisor = state.effectiveDivisor,
            override = state.averageOverrideOf(student.id),
            rounding = state.averageRounding,
            onConfirm = { value ->
                viewModel.setStudentAverageOverride(student, value)
                editingAverage = null
            },
            onClear = {
                viewModel.setStudentAverageOverride(student, null)
                editingAverage = null
            },
            onDismiss = { editingAverage = null }
        )
    }

    editingCell?.let { (student, week) ->
        val current = state.gradeOf(student.id, week)
        var gradeText by remember(student.id, week) {
            mutableStateOf(
                (current as? GradeState.Recorded)?.let { formatGrade(it.value) } ?: ""
            )
        }
        var errorText by remember(student.id, week) { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { editingCell = null },
            title = { Text("${student.name} — الأسبوع $week") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("الحالي: ${gradeStateText(current)}")
                    OutlinedTextField(
                        value = gradeText,
                        onValueChange = {
                            gradeText = it
                            errorText = null
                        },
                        label = { Text("الدرجة من ${formatAverage(state.maxScore)}") },
                        singleLine = true,
                        isError = errorText != null,
                        supportingText = errorText?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "بعد اختيارك هيظهر تأكيد أيوه/لأ قبل أي حفظ.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = gradeText.trim().replace('٫', '.').replace(',', '.')
                        .toDoubleOrNull()
                    when {
                        value == null -> errorText = "اكتب رقم صحيح أو ونص، زي ١٨ أو 18.5"
                        validateGrade(value, state.maxScore) is GradeValidation.Invalid ->
                            errorText = "درجة غير صالحة: لازم من صفر لحد " +
                                "${formatAverage(state.maxScore)} وبخطوة نص."
                        else -> {
                            viewModel.prepareManualGrade(
                                student, week, GradeState.Recorded(value)
                            )
                            editingCell = null
                        }
                    }
                }) { Text("حفظ الدرجة") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        viewModel.prepareManualGrade(student, week, GradeState.Absent)
                        editingCell = null
                    }) { Text("غايب") }
                    TextButton(onClick = {
                        viewModel.prepareManualGrade(student, week, GradeState.Deleted)
                        editingCell = null
                    }) { Text("مسح") }
                    TextButton(onClick = { editingCell = null }) { Text("إلغاء") }
                }
            }
        )
    }
}

@Composable
private fun HeaderCell(text: String, width: Int) {
    Box(
        Modifier
            .width(width.dp)
            .heightIn(min = 52.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outline)
            .padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun GradeCell(
    gradeState: GradeState,
    isCurrentWeek: Boolean,
    onClick: () -> Unit
) {
    val background = when (gradeState) {
        GradeState.Absent -> MaterialTheme.colorScheme.errorContainer
        GradeState.Deleted -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.surface
    }
    val contentColor = when (gradeState) {
        GradeState.Absent -> MaterialTheme.colorScheme.onErrorContainer
        GradeState.Unrecorded, GradeState.Deleted ->
            MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        Modifier
            .width(64.dp)
            .heightIn(min = 56.dp)
            .background(background)
            .border(
                width = if (isCurrentWeek) 1.5.dp else 0.5.dp,
                color = if (isCurrentWeek) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline
                }
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            gradeState.displaySymbol,
            style = MaterialTheme.typography.titleMedium,
            color = contentColor,
            fontWeight = if (gradeState is GradeState.Absent) {
                FontWeight.Bold
            } else {
                FontWeight.Normal
            },
            textAlign = TextAlign.Center
        )
    }
}
