package com.rasd.assistant.ui

import android.Manifest
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rasd.assistant.domain.ParseResult

/**
 * شاشة الأمر الصوتي: زر مايك كبير push-to-talk، نص الأمر المفهوم،
 * تأكيد مرئي+صوتي قبل أي حفظ/تعديل/مسح، وإدخال كيبورد مكافئ لكل أمر.
 * إذن الميكروفون يُطلب هنا عند الحاجة فقط؛ الرفض = كيبورد.
 */
@Composable
fun VoiceCommandScreen(
    state: UiState,
    viewModel: RasdViewModel,
    mode: VoiceMode
) {
    var typedCommand by remember { mutableStateOf("") }
    var gradeAnswer by remember { mutableStateOf("") }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> viewModel.onMicPermissionResult(granted) }

    val title = when (mode) {
        VoiceMode.RECORD -> "تسجيل درجة"
        VoiceMode.RETRIEVE -> "استرجاع درجة"
        VoiceMode.AVERAGE -> "متوسط طالب"
        VoiceMode.GENERAL -> "أمر صوتي"
    }
    val examples = when (mode) {
        VoiceMode.RECORD ->
            "مثال: «سجل أحمد الأسبوع ٥ تقييم خمستاشر واجب عشرة مواظبة عشرة» " +
                "أو «سجل أحمد الأسبوع ٥ تمنتاشر» أو «أحمد غايب الأسبوع ٥» " +
                "أو «عدل واجب أحمد الأسبوع ٥ خليها تمانية» أو «امسح واجب أحمد الأسبوع ٥»"
        VoiceMode.RETRIEVE -> "مثال: «هات درجة أحمد الأسبوع ٥» أو «درجة أحمد كام؟»"
        VoiceMode.AVERAGE -> "مثال: «متوسط أحمد كام؟»"
        VoiceMode.GENERAL ->
            "قول أي حاجة: «طلع متوسط أحمد»، «افتح فصل أول»، «ضيف طالب محمد»، " +
                "«دور على أحمد»، «ابدأ الإملاء»، «صدر إكسل»، «افتح السلة»، " +
                "«احذف فصل أول» (بتأكيد مزدوج)، «تراجع»"
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Text(
            "${state.selectedClass?.name ?: "الفصل"} • الأسبوع الحالي ${state.currentWeek} • " +
                "النهاية العظمى ${formatAverage(state.maxScore)}",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(examples, style = MaterialTheme.typography.bodyLarge)

        state.voiceEngineError?.let { error ->
            Card(Modifier.fillMaxWidth()) {
                Text(error, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }

        // زر المايك الكبير push-to-talk
        val micLabel = when {
            state.isRecording -> "بيسمعك دلوقتي… اضغط تاني لما تخلص"
            state.isTranscribing -> "بيحوّل الصوت لنص…"
            state.micPermissionGranted != true -> "اضغط لتفعيل الميكروفون"
            state.pendingAction != null -> "اضغط واتكلم: أيوه أو لأ"
            else -> "اضغط واتكلم"
        }
        val pulseTransition = rememberInfiniteTransition(label = "mic-pulse")
        val pulse by pulseTransition.animateFloat(
            initialValue = 1f, targetValue = if (state.isRecording) 1.045f else 1f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "mic-scale"
        )
        Button(
            onClick = {
                if (state.micPermissionGranted != true) {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    viewModel.toggleRecording()
                }
            },
            enabled = !state.isTranscribing,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (state.isRecording) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .scale(pulse)
                .heightIn(min = 110.dp)
        ) {
            Text(
                micLabel,
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center
            )
        }
        if (state.isRecording) {
            Text(
                "مستوى صوتك: ${(state.micLevel * 100).toInt()}٪ — لو صفر وانت بتتكلم، قرّب من المايك",
                style = MaterialTheme.typography.bodyLarge
            )
            androidx.compose.material3.LinearProgressIndicator(
                progress = { state.micLevel.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
            // موجة صوت حية من مستوى الميكروفون
            Row(
                Modifier.fillMaxWidth().height(56.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(18) { i ->
                    val factor = 0.35f + 0.65f * kotlin.math.abs(
                        kotlin.math.sin(i * 1.7f)
                    )
                    val barHeight by animateFloatAsState(
                        targetValue = 6f + 46f * state.micLevel.coerceIn(0f, 1f) * factor,
                        animationSpec = tween(120), label = "wave-$i"
                    )
                    Box(
                        Modifier.width(7.dp).height(barHeight.dp)
                            .background(
                                MaterialTheme.colorScheme.error,
                                RoundedCornerShape(50)
                            )
                    )
                }
            }
        }
        if (!state.voiceEngineReady && state.micPermissionGranted == true &&
            !state.isTranscribing
        ) {
            Text(
                "موديل الصوت بيتحمل أول مرة، ممكن ياخد ثواني. تقدر تتكلم وهنستنى تحميله.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        if (state.micPermissionGranted == false) {
            Text(
                "إذن الميكروفون مرفوض، فالكيبورد تحت هو البديل الكامل. " +
                    "تقدر تفعّل الإذن من إعدادات الجهاز لو حبيت الصوت.",
                style = MaterialTheme.typography.bodyMedium
            )
        }

        // إدخال نصي/كيبورد مكافئ لكل أمر
        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("أو اكتب الأمر بالكيبورد", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = typedCommand,
                    onValueChange = { typedCommand = it },
                    label = { Text("الأمر، زي: سجل أحمد الأسبوع ٥ تمنتاشر") },
                    modifier = Modifier.fillMaxWidth()
                )
                BigButton("نفّذ الأمر المكتوب", enabled = typedCommand.isNotBlank()) {
                    viewModel.submitCommandText(typedCommand)
                    typedCommand = ""
                }
            }
        }

        if (state.lastCommandText.isNotBlank()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("الأمر اللي فهمته:", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "«${state.lastCommandText}»",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }

        state.feedback?.let { FeedbackCard(it) }

        // تأكيد قبل أي حفظ/تعديل/مسح: أزرار + صوت (المايك فوق بيقبل أيوه/لأ)
        state.pendingAction?.let { pending ->
            ConfirmationBar(
                pending = pending,
                onConfirm = viewModel::confirmPending,
                onReject = viewModel::rejectPending
            )
        }

        state.pendingClassDeletion?.let { pending ->
            Card(
                Modifier.fillMaxWidth(),
                colors = androidx.compose.material3.CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                )
            ) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        if (pending.step == 1) {
                            "تأكيد أول: حذف ${pending.className}؟"
                        } else {
                            "تأكيد نهائي: حذف ${pending.className} نهائيًا؟"
                        },
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        "هيتعمل نسخة احتياطية داخل التطبيق قبل الحذف. " +
                            "قول «أيوه» أو اضغط الزر، و«لأ» للإلغاء. مفيش حذف صامت.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        BigButton(
                            text = if (pending.step == 1) "أيوه، كمّل" else "أيوه، احذف نهائيًا",
                            onClick = viewModel::confirmClassDeletion,
                            modifier = Modifier.weight(1f),
                            containerColor = MaterialTheme.colorScheme.error
                        )
                        BigOutlinedButton(
                            text = "لأ، إلغاء",
                            onClick = viewModel::rejectClassDeletion,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // حل أسئلة المحلل بأزرار واضحة
        when (val result = state.lastParseResult) {
            is ParseResult.NeedWeek -> {
                SectionTitle("اختار الأسبوع")
                state.allowedWeeks.chunked(4).forEach { rowWeeks ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowWeeks.forEach { week ->
                            FilterChip(
                                selected = false,
                                onClick = { viewModel.resolveNeedWeek(week) },
                                label = {
                                    Text(
                                        "أسبوع $week",
                                        modifier = Modifier.padding(vertical = 10.dp)
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            is ParseResult.Ambiguous -> {
                SectionTitle("قصدك مين؟")
                result.candidates.forEachIndexed { index, candidate ->
                    BigButton("${index + 1}. ${candidate.name}") {
                        viewModel.resolveAmbiguous(candidate)
                    }
                }
            }
            is ParseResult.NeedStudent -> {
                SectionTitle("اختار الطالب")
                if (state.students.isEmpty()) {
                    EmptyMessage("الكشف فاضي. ضيف الطلاب من قائمة الطلاب الأول.")
                }
                state.students.forEachIndexed { index, student ->
                    BigOutlinedButton("${index + 1}. ${student.name}") {
                        viewModel.resolveNeedStudent(student)
                    }
                }
            }
            is ParseResult.NeedGrade -> {
                SectionTitle("الدرجة كام؟")
                OutlinedTextField(
                    value = gradeAnswer,
                    onValueChange = { gradeAnswer = it },
                    label = {
                        Text(
                            result.component?.let { component ->
                                "درجة ${component.arabicName} " +
                                    "(من ${component.maxScore.toInt()})"
                            } ?: "الدرجة أو: غايب"
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                BigButton("كمّل الأمر", enabled = gradeAnswer.isNotBlank()) {
                    viewModel.resolveNeedGrade(gradeAnswer)
                    gradeAnswer = ""
                }
                if (result.component == null) {
                    BigOutlinedButton("غايب") {
                        viewModel.resolveNeedGrade("غايب")
                    }
                }
            }
            is ParseResult.NotFound -> {
                BigOutlinedButton("افتح قائمة الطلاب للإضافة/المراجعة") {
                    viewModel.navigate(Screen.Students)
                }
            }
            else -> Unit
        }

        BigOutlinedButton("تراجع عن آخر عملية") { viewModel.undoLast() }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("سجل تشخيص الصوت", style = MaterialTheme.typography.titleMedium)
                Text(
                    state.voiceDiagnostics.ifBlank { "لا أحداث بعد" },
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

}
}
