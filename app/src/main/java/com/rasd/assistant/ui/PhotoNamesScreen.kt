package com.rasd.assistant.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rasd.assistant.ocr.NameWarning
import com.rasd.assistant.ocr.RejectReason
import com.rasd.assistant.ocr.ReviewEntry
import com.rasd.assistant.ocr.ReviewIssue
import com.rasd.assistant.ocr.ReviewOrigin

/**
 * أسماء من صورة سجل رصد: اختيار صورة من منتقي النظام، نسخها للكاش،
 * قراءة Tesseract للأسماء المطبوعة في خيط خلفي، ثم مراجعة قابلة
 * للتحرير/الحذف/الإضافة/النقل، وتأكيد صريح قبل الحفظ. لا حفظ
 * تلقائي أبدًا، وفشل القراءة يفتح إدخالًا يدويًا/لصقًا في نفس القائمة.
 */
@Composable
fun PhotoNamesScreen(state: UiState, viewModel: RasdViewModel) {
    val photoState = state.photoState
    val session = photoState.session
    var pasteText by remember { mutableStateOf("") }
    var confirmingSave by remember { mutableStateOf(false) }
    var confirmingPasteReplace by remember { mutableStateOf(false) }
    var showRejected by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.onPhotoPicked(uri)
    }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.onPhotoPicked(uri)
    }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "أسماء من صورة سجل",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                "للفصل الحالي: ${state.selectedClass?.name ?: "—"} " +
                    "(${state.students.size} طالب موجود). الأسماء المحفوظة " +
                    "هتتضاف بعد آخر طالب بالترتيب، مش هتستبدل الموجود.",
                style = MaterialTheme.typography.bodyLarge
            )
        }

        item {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "قبل ما تختار الصورة",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        "• قصّ الصورة على عمود الأسماء بس (ومعه رقم الجلوس " +
                            "لو أمكن) من محرر صور الموبايل قبل اختيارها؛ " +
                            "صورة الصفحة كاملة بأعمدة الدرجات هتخلط القراءة.\n" +
                            "• القراءة للأسماء المطبوعة بس. الخط اليدوي " +
                            "(أسماء أو درجات باليد) مش مدعوم موثوقًا، " +
                            "ويدخل يدويًا في قائمة المراجعة تحت.\n" +
                            "• صوّر مستقيم وبإضاءة كويسة ومن غير ظل. " +
                            "النتيجة اقتراحات للمراجعة، ومفيش اسم بيتحفظ " +
                            "إلا بعد تأكيدك الصريح.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(
                    "اختيار صورة عمود الأسماء",
                    enabled = !photoState.busy
                ) {
                    photoPicker.launch(
                        PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly
                        )
                    )
                }
                BigOutlinedButton(
                    "اختيار صورة من الملفات",
                    enabled = !photoState.busy
                ) {
                    filePicker.launch(arrayOf("image/*"))
                }
                BigOutlinedButton(
                    "إدخال يدوي من غير صورة",
                    enabled = !photoState.busy
                ) {
                    viewModel.startManualPhotoNames()
                }
            }
        }

        if (photoState.busy) {
            item {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        "بيقرأ الصورة… ممكن ياخد ثواني.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }

        photoState.imagePath?.let { path ->
            item {
                val bitmap = remember(path) { decodeSampledBitmap(path) }
                if (bitmap != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "الصورة اللي بتتراجع منها الأسماء:",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "صورة عمود أسماء سجل الرصد",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                        )
                    }
                }
            }
        }

        photoState.error?.let { error ->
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

        photoState.report?.let { report ->
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                ) {
                    Text(
                        report,
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyLarge
                    )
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
                        "أو الصق الأسماء (كل اسم في سطر، بالترتيب)",
                        style = MaterialTheme.typography.titleMedium
                    )
                    OutlinedTextField(
                        value = pasteText,
                        onValueChange = { pasteText = it },
                        label = { Text("الصق الأسماء هنا") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp)
                    )
                    BigOutlinedButton(
                        "حط الملصوق في قائمة المراجعة",
                        enabled = pasteText.isNotBlank() && !photoState.busy
                    ) {
                        if (session != null && session.entries.isNotEmpty()) {
                            confirmingPasteReplace = true
                        } else {
                            viewModel.applyPastedPhotoNames(pasteText)
                            pasteText = ""
                        }
                    }
                }
            }
        }

        if (session != null) {
            item {
                SectionTitle("مراجعة الأسماء (${session.size})")
                Text(
                    "راجع كل اسم مقابل الصورة، عدّل أو احذف أو ضيف الناقص " +
                        "(خصوصًا المكتوب بخط اليد)، ورتّب فوق/تحت. " +
                        "الحفظ بعد تأكيد صريح بس.",
                    style = MaterialTheme.typography.bodyMedium
                )
                session.validate().forEach { issue ->
                    Text(
                        reviewIssueText(issue),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (issue is ReviewIssue.DuplicateName) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (session.rejected.isNotEmpty()) {
                    TextButton(onClick = { showRejected = !showRejected }) {
                        Text(
                            "أسطر اترفضت كعناوين/أرقام: " +
                                "${session.rejected.size} " +
                                if (showRejected) "(إخفاء)" else "(عرض)"
                        )
                    }
                    if (showRejected) {
                        session.rejected.forEach { rejected ->
                            Text(
                                "• «${rejected.rawText}» — " +
                                    rejectReasonText(rejected.reason),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            if (session.entries.isEmpty()) {
                item {
                    EmptyMessage(
                        "القائمة فاضية. ضيف اسمًا يدويًا، أو الصق الأسماء، " +
                            "أو اختار صورة مقصوصة على عمود الأسماء."
                    )
                }
            }

            itemsIndexed(
                session.entries,
                key = { _, entry -> entry.id }
            ) { index, entry ->
                ReviewEntryCard(
                    index = index,
                    entry = entry,
                    isFirst = index == 0,
                    isLast = index == session.entries.lastIndex,
                    onEdit = { viewModel.editPhotoName(entry.id, it) },
                    onRemove = { viewModel.removePhotoName(entry.id) },
                    onAddAfter = { viewModel.addPhotoName(entry.id) },
                    onMove = { delta -> viewModel.movePhotoName(entry.id, delta) }
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigOutlinedButton("ضيف اسم في الآخر") {
                        viewModel.addPhotoName()
                    }
                    BigButton(
                        "حفظ ${session.size} اسم بعد التأكيد",
                        enabled = session.canConfirm && !photoState.busy
                    ) {
                        confirmingSave = true
                    }
                    BigOutlinedButton("إلغاء ومسح الصورة المؤقتة") {
                        viewModel.cancelPhotoNames()
                    }
                }
            }
        }
    }

    if (confirmingPasteReplace) {
        AlertDialog(
            onDismissRequest = { confirmingPasteReplace = false },
            title = { Text("استبدال قائمة المراجعة؟") },
            text = {
                Text(
                    "القائمة الحالية فيها ${session?.size ?: 0} اسم؛ " +
                        "اللصق هيستبدلها بالملصوق. مفيش حاجة اتحفظت لسه."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingPasteReplace = false
                    viewModel.applyPastedPhotoNames(pasteText)
                    pasteText = ""
                }) { Text("أيوه، استبدل") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingPasteReplace = false }) {
                    Text("لأ، خلي القائمة")
                }
            }
        )
    }

    if (confirmingSave && session != null) {
        AlertDialog(
            onDismissRequest = { confirmingSave = false },
            title = { Text("تأكيد حفظ الأسماء؟") },
            text = {
                Text(
                    "هيتحفظ ${session.size} اسم في فصل " +
                        "«${state.selectedClass?.name ?: "الحالي"}» بالترتيب " +
                        "المعروض، بعد آخر طالب موجود (${state.students.size} " +
                        "حاليًا) وبأرقام جلوس تسلسلية. الأسماء الموجودة " +
                        "مش هتتغير، وصورة الكاش المؤقتة هتتمسح بعد الحفظ."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingSave = false
                    viewModel.confirmPhotoNamesSave()
                }) { Text("أيوه، احفظ الأسماء") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingSave = false }) {
                    Text("لأ، أراجع تاني")
                }
            }
        )
    }
}

@Composable
private fun ReviewEntryCard(
    index: Int,
    entry: ReviewEntry,
    isFirst: Boolean,
    isLast: Boolean,
    onEdit: (String) -> Unit,
    onRemove: () -> Unit,
    onAddAfter: () -> Unit,
    onMove: (Int) -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = entry.text,
                onValueChange = onEdit,
                label = { Text("${index + 1}. الاسم") },
                singleLine = true,
                isError = entry.text.isBlank(),
                supportingText = if (entry.text.isBlank()) {
                    { Text("سطر فارغ: اكتب الاسم أو احذفه قبل الحفظ") }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth()
            )
            val meta = listOfNotNull(
                if (entry.origin == ReviewOrigin.OCR) {
                    "من الصورة"
                } else {
                    "يدوي"
                },
                entry.seatNumberHint?.let { "رقم جلوس مقروء: $it" },
                if (!entry.edited) {
                    entry.confidence?.let { "ثقة القراءة: ${it.toInt()}٪" }
                } else {
                    "اتعدل يدويًا"
                }
            ).joinToString(" • ")
            Text(meta, style = MaterialTheme.typography.bodySmall)
            if (!entry.edited && entry.warnings.isNotEmpty()) {
                Text(
                    "تنبيهات: " + entry.warnings.joinToString("، ") {
                        warningText(it)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = { onMove(-1) },
                    enabled = !isFirst,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) { Text("فوق") }
                OutlinedButton(
                    onClick = { onMove(1) },
                    enabled = !isLast,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) { Text("تحت") }
                OutlinedButton(
                    onClick = onAddAfter,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) { Text("ضيف بعده") }
                OutlinedButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) { Text("حذف") }
            }
        }
    }
}

private fun warningText(warning: NameWarning): String = when (warning) {
    NameWarning.LOW_CONFIDENCE -> "ثقة قراءة منخفضة، راجع الحروف"
    NameWarning.SINGLE_WORD -> "كلمة واحدة، قد يكون ناقصًا"
    NameWarning.LONG_LINE -> "سطر طويل، قد يكون اسمين مدمجين"
    NameWarning.CONTAINS_FOREIGN_CHARS -> "فيه حروف غريبة اتشالت"
    NameWarning.DUPLICATE -> "مكرر في القائمة"
    NameWarning.SEAT_SEQUENCE_BREAK -> "رقم الجلوس كسر التسلسل"
}

private fun rejectReasonText(reason: RejectReason): String = when (reason) {
    RejectReason.EMPTY -> "سطر فارغ"
    RejectReason.NO_ARABIC -> "بلا حروف عربية"
    RejectReason.NUMBERS_ONLY -> "أرقام بس"
    RejectReason.HEADER -> "عنوان سجل"
    RejectReason.TOO_SHORT -> "قصير جدًا"
}

private fun reviewIssueText(issue: ReviewIssue): String = when (issue) {
    ReviewIssue.Empty -> "مفيش أسماء للحفظ لسه."
    is ReviewIssue.BlankEntry -> "فيه سطر فارغ: اكتبه أو احذفه قبل الحفظ."
    is ReviewIssue.DuplicateName ->
        "تنبيه: «${issue.text}» مكرر ${issue.entryIds.size} مرات؛ " +
            "ممكن يكون طالبين بنفس الاسم أو قراءة مزدوجة، والحفظ مسموح."
}

/** فك الصورة مصغرة للعرض فقط، حتى لا تحمل ذاكرة الشاشة صورة كاملة. */
private fun decodeSampledBitmap(path: String): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 1024 ||
        bounds.outHeight / (sample * 2) >= 1024
    ) {
        sample *= 2
    }
    return runCatching {
        BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )
    }.getOrNull()
}
