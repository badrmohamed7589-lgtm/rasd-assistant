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
import androidx.compose.foundation.verticalScroll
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
import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.GradeComponent
import com.rasd.assistant.domain.GradeValidation
import com.rasd.assistant.domain.Student
import com.rasd.assistant.domain.WeekGrade
import com.rasd.assistant.domain.formatGrade
import com.rasd.assistant.domain.validateComponent
import com.rasd.assistant.domain.validateGrade

/**
 * جدول درجات يدوي بثلاث خانات لكل أسبوع: تقييم أسبوعي من 20 +
 * كراس واجب من 10 + مواظبة وسلوك من 10 = مجموع تلقائي من 40،
 * ثم المتوسط (÷المقسوم الفعلي وبطريقة تقريب العرض).
 * الغياب «غ»، وغير المرصود «—»، والمجموع القديم بلا خانات يُعلَّم
 * «بلا خانات» ولا يُوزَّع تخمينًا، والمتوسط المعدّل يدويًا بشارة.
 * الضغط على خانة أسبوع يفتح تحرير الخانات يدويًا، وكل حفظ يمر
 * بنفس تأكيد أيوه/لأ قبل التنفيذ؛ والضغط على المتوسط لتعديله.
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
            "كل أسبوع: تقييم من 20 + واجب من 10 + مواظبة من 10 = مجموع من 40 • " +
                "غ = غائب • — = غير مرصود • المتوسط ÷${state.effectiveDivisor}" +
                (if (state.divisorOverride != null) " (مقسوم يدوي)" else " (عدد الأسابيع)") +
                " • اضغط خانة أسبوع لتحرير خاناته، وخانة المتوسط لتعديله يدويًا. " +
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
            // رأس الجدول: كل أسبوع عمود يعرض خاناته الثلاث ومجموعه.
            Row {
                HeaderCell("الطالب", width = 190)
                state.allowedWeeks.forEach { week ->
                    HeaderCell(
                        if (week == state.currentWeek) {
                            "أسبوع $week ●"
                        } else {
                            "أسبوع $week"
                        },
                        subtitle = "ت20 • و10 • م10",
                        width = 104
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
                                .heightIn(min = 88.dp)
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
                            WeekGradeCell(
                                weekGrade = state.weekGradeOf(student.id, week),
                                isCurrentWeek = week == state.currentWeek,
                                onClick = { editingCell = student to week }
                            )
                        }
                        Box(
                            Modifier
                                .width(104.dp)
                                .heightIn(min = 88.dp)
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
        WeekGradeEditDialog(
            student = student,
            week = week,
            current = state.weekGradeOf(student.id, week),
            onPrepare = { write ->
                viewModel.prepareManualGrade(student, week, write)
                editingCell = null
            },
            onDismiss = { editingCell = null }
        )
    }
}

/**
 * تحرير أسبوع يدويًا: ثلاث خانات (الفارغ يبقى كما هو، ومسح خانة
 * بعينها بزرها)، أو مجموع صريح بلا خانات، أو غياب، أو مسح الأسبوع.
 * لا حفظ هنا: الاختيار يجهّز تأكيد أيوه/لأ في الشاشة.
 */
@Composable
private fun WeekGradeEditDialog(
    student: Student,
    week: Int,
    current: WeekGrade,
    onPrepare: (PendingWrite) -> Unit,
    onDismiss: () -> Unit
) {
    var assessmentText by remember(student.id, week) {
        mutableStateOf(current.components.assessment?.let { formatGrade(it) } ?: "")
    }
    var homeworkText by remember(student.id, week) {
        mutableStateOf(current.components.homework?.let { formatGrade(it) } ?: "")
    }
    var attendanceText by remember(student.id, week) {
        mutableStateOf(current.components.attendance?.let { formatGrade(it) } ?: "")
    }
    var totalText by remember(student.id, week) {
        mutableStateOf(
            current.legacyTotal?.let { formatGrade(it) } ?: ""
        )
    }
    var errorText by remember(student.id, week) { mutableStateOf<String?>(null) }

    fun enteredComponents(): ComponentScores? {
        val texts = listOf(
            GradeComponent.ASSESSMENT to assessmentText,
            GradeComponent.HOMEWORK to homeworkText,
            GradeComponent.ATTENDANCE to attendanceText
        )
        var scores = ComponentScores.EMPTY
        for ((component, text) in texts) {
            if (text.isBlank()) continue
            val value = normalizeNumberText(text).toDoubleOrNull()
            if (value == null ||
                validateComponent(value, component) is GradeValidation.Invalid
            ) {
                errorText = "خانة ${component.arabicName} لازم تكون رقمًا من " +
                    "صفر لحد ${formatGrade(component.maxScore)} وبخطوة نص."
                return null
            }
            scores = scores.with(component, value)
        }
        if (scores.isEmpty) {
            errorText = "اكتب خانة واحدة على الأقل، أو استخدم المجموع/الغياب/المسح."
            return null
        }
        return scores
    }

    val enteredTotal = listOf(assessmentText, homeworkText, attendanceText)
        .mapNotNull { normalizeNumberText(it).toDoubleOrNull() }
        .takeIf { it.isNotEmpty() }
        ?.sum()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${student.name} — الأسبوع $week") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("الحالي: ${weekGradeText(current)}")
                if (current.isLegacyTotalOnly) {
                    Text(
                        "تنبيه: ده مجموع قديم بلا خانات؛ حفظ خانات هيستبدله " +
                            "بالمذكور بس، والقديم يفضل في سجل التعديلات.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                ComponentField(
                    component = GradeComponent.ASSESSMENT,
                    value = assessmentText,
                    onValueChange = {
                        assessmentText = it
                        errorText = null
                    },
                    canClear = current.components.assessment != null,
                    onClear = {
                        onPrepare(
                            PendingWrite.Component(GradeComponent.ASSESSMENT, null)
                        )
                    }
                )
                ComponentField(
                    component = GradeComponent.HOMEWORK,
                    value = homeworkText,
                    onValueChange = {
                        homeworkText = it
                        errorText = null
                    },
                    canClear = current.components.homework != null,
                    onClear = {
                        onPrepare(
                            PendingWrite.Component(GradeComponent.HOMEWORK, null)
                        )
                    }
                )
                ComponentField(
                    component = GradeComponent.ATTENDANCE,
                    value = attendanceText,
                    onValueChange = {
                        attendanceText = it
                        errorText = null
                    },
                    canClear = current.components.attendance != null,
                    onClear = {
                        onPrepare(
                            PendingWrite.Component(GradeComponent.ATTENDANCE, null)
                        )
                    }
                )
                Text(
                    "المجموع من الخانات المكتوبة: " +
                        (enteredTotal?.let { formatGrade(it) } ?: "—") +
                        " من 40. الخانة الفارغة تفضل زي ما هي؛ " +
                        "لمسح خانة استخدم زر «مسح» جنبها.",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = totalText,
                    onValueChange = {
                        totalText = it
                        errorText = null
                    },
                    label = { Text("أو مجموع الأسبوع كله بلا خانات (من 40)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorText != null) {
                    Text(
                        errorText!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    "بعد اختيارك هيظهر تأكيد أيوه/لأ بالخانات والمجموع قبل أي حفظ.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        },
        confirmButton = {
            Column {
                TextButton(onClick = {
                    enteredComponents()?.let {
                        onPrepare(PendingWrite.Components(it))
                    }
                }) { Text("حفظ الخانات") }
                TextButton(onClick = {
                    val value = normalizeNumberText(totalText).toDoubleOrNull()
                    when {
                        value == null ->
                            errorText = "اكتب المجموع رقمًا صحيحًا أو ونص، زي 35 أو 35.5"
                        validateGrade(value) is GradeValidation.Invalid ->
                            errorText = "المجموع لازم يكون من صفر لحد 40 وبخطوة نص."
                        else -> onPrepare(PendingWrite.Total(value))
                    }
                }) { Text("حفظ كمجموع بلا خانات") }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    onPrepare(PendingWrite.Absence)
                }) { Text("غايب") }
                TextButton(onClick = {
                    onPrepare(PendingWrite.DeleteWeek)
                }) { Text("مسح الأسبوع") }
                TextButton(onClick = onDismiss) { Text("إلغاء") }
            }
        }
    )
}

@Composable
private fun ComponentField(
    component: GradeComponent,
    value: String,
    onValueChange: (String) -> Unit,
    canClear: Boolean,
    onClear: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = {
                Text(
                    "${component.arabicName} (من ${formatGrade(component.maxScore)})"
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f)
        )
        if (canClear) {
            TextButton(onClick = onClear) { Text("مسح") }
        }
    }
}

@Composable
private fun HeaderCell(text: String, width: Int, subtitle: String? = null) {
    Box(
        Modifier
            .width(width.dp)
            .heightIn(min = 52.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outline)
            .padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/** خلية أسبوع: المجموع كبيرًا، وتحته تقييم/واجب/مواظبة كلٌّ في سطر. */
@Composable
private fun WeekGradeCell(
    weekGrade: WeekGrade,
    isCurrentWeek: Boolean,
    onClick: () -> Unit
) {
    val background = when {
        weekGrade.isAbsent -> MaterialTheme.colorScheme.errorContainer
        weekGrade.isDeleted -> MaterialTheme.colorScheme.surfaceVariant
        else -> MaterialTheme.colorScheme.surface
    }
    val contentColor = when {
        weekGrade.isAbsent -> MaterialTheme.colorScheme.onErrorContainer
        !weekGrade.isObserved -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        Modifier
            .width(104.dp)
            .heightIn(min = 88.dp)
            .background(background)
            .border(
                width = if (isCurrentWeek) 1.5.dp else 0.5.dp,
                color = if (isCurrentWeek) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                when {
                    weekGrade.isAbsent -> "غ"
                    weekGrade.isObserved ->
                        "مجموع ${formatGrade(weekGrade.effectiveValue)}"
                    else -> "—"
                },
                style = MaterialTheme.typography.titleMedium,
                color = contentColor,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            when {
                weekGrade.isDeleted -> Text(
                    "ممسوح",
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor
                )
                weekGrade.isAbsent -> Text(
                    "غائب",
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor
                )
                weekGrade.isLegacyTotalOnly -> Text(
                    "بلا خانات",
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor
                )
                else -> GradeComponent.entries.forEach { component ->
                    Text(
                        "${component.shortName} " +
                            weekGrade.componentSymbol(component),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
