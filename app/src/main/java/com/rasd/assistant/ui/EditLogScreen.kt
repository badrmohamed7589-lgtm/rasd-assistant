package com.rasd.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** سجل التعديلات للفصل الحالي: كل حفظ/تعديل/مسح بتوقيته ووصفه. */
@Composable
fun EditLogScreen(state: UiState, viewModel: RasdViewModel) {
    LazyColumn(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "سجل تعديلات ${state.selectedClass?.name ?: "الفصل"}",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                "كل عملية اتأكدت واتحفظت متسجلة هنا، الأحدث فوق.",
                style = MaterialTheme.typography.bodyLarge
            )
        }

        if (state.editLog.isEmpty()) {
            item {
                EmptyMessage("مفيش تعديلات متسجلة في الفصل ده لسه.")
            }
        }

        items(state.editLog, key = { it.id }) { entry ->
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(entry.description, style = MaterialTheme.typography.bodyLarge)
                    val meta = buildList {
                        if (entry.studentName.isNotBlank()) add(entry.studentName)
                        entry.week?.let { add("الأسبوع $it") }
                        add(formatDateTime(entry.timestampMillis))
                    }.joinToString(" • ")
                    Text(meta, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        item {
            BigOutlinedButton("تراجع عن آخر عملية") { viewModel.undoLast() }
        }
    }
}
