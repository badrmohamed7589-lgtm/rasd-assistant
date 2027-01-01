package com.rasd.assistant.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * تصدير وتقارير: CSV/XLSX/PDF مشاركة أو حفظ عبر SAF،
 * ونسخ احتياطي/استعادة (الاستعادة بتأكيد صريح لأنها تستبدل البيانات).
 * التنفيذ الفعلي في حزمة export عبر RasdViewModel.
 */
@Composable
fun ExportScreen(state: UiState, viewModel: RasdViewModel) {
    var pendingSaveFormat by remember {
        mutableStateOf<RasdViewModel.ExportFormat?>(null)
    }
    var confirmingRestore by remember { mutableStateOf(false) }
    var restoreUriText by remember { mutableStateOf<String?>(null) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val format = pendingSaveFormat
        pendingSaveFormat = null
        if (uri != null && format != null) {
            viewModel.saveExportTo(format, uri)
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gzip")
    ) { uri ->
        if (uri != null) viewModel.backupTo(uri)
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            restoreUriText = uri.toString()
            confirmingRestore = true
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("تصدير وتقارير", style = MaterialTheme.typography.headlineMedium)
        Text(
            "تقرير ${state.selectedClass?.name ?: "الفصل"}: " +
                "${state.students.size} طالب × ${state.allowedWeeks.size} أسبوع مسموح + " +
                "المتوسط (÷${state.effectiveDivisor}" +
                (if (state.divisorOverride != null) " مقسوم يدوي" else "") +
                "). درجات أسابيع غير مسموحة مستبعدة، والمتوسطات المعدّلة " +
                "يدويًا بتظهر مميزة بعلامة * وبطريقة التقريب المختارة.",
            style = MaterialTheme.typography.bodyLarge
        )
        if (state.busy) {
            Text("جاري التنفيذ…", style = MaterialTheme.typography.bodyLarge)
        }

        RasdViewModel.ExportFormat.entries.forEach { format ->
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "تقرير ${format.label}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        when (format) {
                            RasdViewModel.ExportFormat.CSV ->
                                "ملف نصي يفتح في Excel وغيره."
                            RasdViewModel.ExportFormat.XLSX ->
                                "جدول Excel منسق بالدرجات والمتوسطات."
                            RasdViewModel.ExportFormat.PDF ->
                                "كشف جاهز للطباعة أو الإرسال."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    BigButton(
                        "مشاركة ${format.label}",
                        enabled = !state.busy && state.students.isNotEmpty()
                    ) {
                        viewModel.shareExport(format)
                    }
                    BigOutlinedButton(
                        "حفظ ${format.label} في ملف",
                        enabled = !state.busy && state.students.isNotEmpty()
                    ) {
                        pendingSaveFormat = format
                        val className = state.selectedClass?.name ?: "فصل"
                        saveLauncher.launch("كشف-$className.${format.label.lowercase()}")
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("نسخة احتياطية", style = MaterialTheme.typography.titleMedium)
                Text(
                    "النسخة فيها الفصول والطلاب والدرجات والإعدادات. " +
                        "احفظها بره الجهاز (فلاشة/كمبيوتر) عشان لو الجهاز ضاع.",
                    style = MaterialTheme.typography.bodyMedium
                )
                BigButton("اعمل نسخة احتياطية", enabled = !state.busy) {
                    backupLauncher.launch("rasd-backup.rasdbackup")
                }
                BigOutlinedButton("استعادة نسخة احتياطية", enabled = !state.busy) {
                    restoreLauncher.launch(arrayOf("*/*"))
                }
            }
        }
    }

    if (confirmingRestore) {
        AlertDialog(
            onDismissRequest = {
                confirmingRestore = false
                restoreUriText = null
            },
            title = { Text("استعادة النسخة الاحتياطية؟") },
            text = {
                Text(
                    "الاستعادة هتستبدل البيانات الحالية (فصول وطلاب ودرجات) " +
                        "ببيانات النسخة. اعمل نسخة احتياطية من الحالي الأول لو محتاجها."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val uriText = restoreUriText
                    confirmingRestore = false
                    restoreUriText = null
                    if (uriText != null) {
                        viewModel.restoreFrom(android.net.Uri.parse(uriText))
                    }
                }) { Text("أيوه، استعيد") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmingRestore = false
                    restoreUriText = null
                }) { Text("لأ، إلغاء") }
            }
        )
    }
}
