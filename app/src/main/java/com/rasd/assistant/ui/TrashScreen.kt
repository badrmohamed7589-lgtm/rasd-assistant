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

/** سلة المحذوفات: كل محذوف يقعد ٣٠ يومًا قابلًا للاسترجاع، وبعدها حذف نهائي. */
@Composable
fun TrashScreen(state: UiState, viewModel: RasdViewModel) {
    LazyColumn(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("سلة المحذوفات", style = MaterialTheme.typography.headlineMedium)
            Text(
                "المحذوف بيقعد هنا ٣٠ يوم من يوم حذفه، وبعدها بيتمسح نهائيًا. " +
                    "الاسترجاع بيرجّعه زي ما كان.",
                style = MaterialTheme.typography.bodyLarge
            )
        }

        if (state.trash.isEmpty()) {
            item { EmptyMessage("السلة فاضية. مفيش حاجة محذوفة.") }
        }

        items(state.trash, key = { it.id }) { item ->
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(item.description, style = MaterialTheme.typography.titleMedium)
                    val meta = listOf(item.studentName, item.className)
                        .filter { it.isNotBlank() }.joinToString(" • ")
                    if (meta.isNotBlank()) {
                        Text(meta, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        "اتحذف: ${formatDateTime(item.deletedAtMillis)} • " +
                            "الحذف النهائي بعد ${daysLeft(item.expiresAtMillis)} يوم " +
                            "(${formatDateTime(item.expiresAtMillis)})",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    BigButton("استرجاع") { viewModel.restoreTrashItem(item) }
                }
            }
        }
    }
}
