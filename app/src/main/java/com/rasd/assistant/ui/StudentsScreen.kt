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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rasd.assistant.domain.ArabicText
import com.rasd.assistant.domain.Student

/**
 * قائمة الطلاب: بحث فوري، لصق أسماء متعددة الأسطر بالترتيب،
 * استيراد CSV عبر SAF، إضافة/تعديل/حذف بتأكيد (الحذف للسلة).
 * بطاقة كل طالب تعرض متوسطه الفعلي (÷المقسوم الفعلي، وبطريقة
 * التقريب المختارة) مع تعديله يدويًا أو إلغاء التعديل اليدوي.
 */
@Composable
fun StudentsScreen(state: UiState, viewModel: RasdViewModel) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var pasteText by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Student?>(null) }
    var deleting by remember { mutableStateOf<Student?>(null) }
    var editingAverage by remember { mutableStateOf<Student?>(null) }

    val csvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()
                    ?.use { it.readText() }
            }.getOrNull()
            if (text.isNullOrBlank()) {
                viewModel.importStudentsCsv("")
            } else {
                viewModel.importStudentsCsv(text)
            }
        }
    }

    val filtered = remember(state.students, search) {
        val query = ArabicText.normalize(search.trim())
        if (query.isEmpty()) {
            state.students
        } else {
            state.students.filter { ArabicText.normalize(it.name).contains(query) }
        }
    }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "طلاب ${state.selectedClass?.name ?: "الفصل"} (${state.students.size})",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                "الترتيب هنا هو ترتيب الكشف/رقم الجلوس، وهو ترتيب إملاء المتوسطات.",
                style = MaterialTheme.typography.bodyMedium
            )
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("بحث فوري بالاسم") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("إضافة طالب واحد", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("اسم الطالب") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    BigButton("ضيف الطالب", enabled = newName.isNotBlank()) {
                        viewModel.addStudent(newName)
                        newName = ""
                    }
                }
            }
        }

        item {
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "لصق كشف أسماء (كل اسم في سطر، بالترتيب)",
                        style = MaterialTheme.typography.titleMedium
                    )
                    OutlinedTextField(
                        value = pasteText,
                        onValueChange = { pasteText = it },
                        label = { Text("الصق الأسماء هنا") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp)
                    )
                    BigButton("ضيف كل الأسماء بالترتيب", enabled = pasteText.isNotBlank()) {
                        viewModel.addStudentsFromText(pasteText)
                        pasteText = ""
                    }
                    BigOutlinedButton("استيراد من ملف CSV") {
                        csvLauncher.launch(
                            arrayOf("text/csv", "text/comma-separated-values", "text/plain")
                        )
                    }
                    Text(
                        "في CSV الاسم بيكون في أول عمود، وسطر العنوان «الاسم» بيتلغي تلقائيًا.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                EmptyMessage(
                    if (state.students.isEmpty()) {
                        "الكشف فاضي. الصق الأسماء بالترتيب أو استورد CSV عشان تبدأ الرصد."
                    } else {
                        "مفيش طالب مطابق لبحث «$search»."
                    }
                )
            }
        }

        itemsIndexed(filtered, key = { _, student -> student.id }) { _, student ->
            val seat = state.students.indexOf(student) + 1
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "$seat. ${student.name}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    val computed = state.computedAverageOf(student.id)
                    val override = state.averageOverrideOf(student.id)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "المتوسط (÷${state.effectiveDivisor}): " +
                                formatAverageDisplay(
                                    computed.average, state.averageRounding, override
                                ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (override != null) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        if (override != null) ManualAverageBadge()
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { editingAverage = student },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp)
                        ) { Text("تعديل المتوسط") }
                        if (override != null) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.setStudentAverageOverride(student, null)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                            ) { Text("إلغاء التعديل اليدوي") }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { editing = student },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp)
                        ) { Text("تعديل الاسم") }
                        OutlinedButton(
                            onClick = { deleting = student },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp)
                        ) { Text("حذف من الكشف") }
                    }
                }
            }
        }
        if (state.inactiveStudents.isNotEmpty()) {
            item {
                SectionTitle("محذوفون من الكشف (درجاتهم محفوظة)")
            }
            itemsIndexed(
                state.inactiveStudents,
                key = { _, student -> "inactive-" + student.id }
            ) { _, student ->
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(student.name, style = MaterialTheme.typography.titleMedium)
                        BigOutlinedButton("استرجاع للكشف") {
                            viewModel.restoreStudent(student)
                        }
                    }
                }
            }
        }
    }

    editing?.let { student ->
        var editedName by remember(student.id) { mutableStateOf(student.name) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("تعديل اسم الطالب") },
            text = {
                OutlinedTextField(
                    value = editedName,
                    onValueChange = { editedName = it },
                    label = { Text("الاسم الجديد") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.updateStudent(student.id, editedName)
                        editing = null
                    },
                    enabled = editedName.isNotBlank()
                ) { Text("احفظ") }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text("إلغاء") }
            }
        )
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

    deleting?.let { student ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("حذف ${student.name}؟") },
            text = {
                Text(
                    "الطالب هيتشال من الكشف النشط ودرجاته هتفضل محفوظة، " +
                        "وتقدر ترجّعه أي وقت من قسم «محذوفون من الكشف» تحت القائمة."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteStudent(student)
                    deleting = null
                }) { Text("أيوه، احذف من الكشف") }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("لأ، خليه") }
            }
        )
    }
}
