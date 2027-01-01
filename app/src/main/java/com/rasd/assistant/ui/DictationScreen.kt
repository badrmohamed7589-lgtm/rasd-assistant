package com.rasd.assistant.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rasd.assistant.domain.DictationEvent
import com.rasd.assistant.domain.DictationStateKind

/**
 * إملاء المتوسطات: بطاقة ملء الشاشة (رقم، اسم، متوسط ضخم، شريط تقدم،
 * مؤشر بيتكلم/بيسمع/متوقف) و٥ أزرار. مربوطة بـDictationMachine وTTS عربي،
 * والميكروفون مغلق أثناء النطق. بديل بصري كامل عند غياب صوت عربي.
 * المتوسط الفعلي (÷المقسوم الفعلي) بطريقة تقريب العرض/النطق؛ المعدّل
 * يدويًا يتنطق بقيمته اليدوية ومميز بشارة ولون مختلف، وقابل للتعديل
 * من البطاقة نفسها.
 */
@Composable
fun DictationScreen(state: UiState, viewModel: RasdViewModel) {
    var typedCommand by remember { mutableStateOf("") }
    var editingAverage by remember {
        mutableStateOf<com.rasd.assistant.domain.Student?>(null)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> viewModel.onMicPermissionResult(granted) }

    val dictation = state.dictation
    val student = state.students.getOrNull(dictation.index)
    val computedAverage = student?.let { state.computedAverageOf(it.id).average }
    val averageOverride = student?.let { state.averageOverrideOf(it.id) }

    val statusText = when {
        state.isSpeaking || dictation.kind == DictationStateKind.SPEAKING -> "بيتكلم…"
        state.isRecording -> "بيسمع أمرك…"
        dictation.kind == DictationStateKind.LISTENING -> "بيسمع (قول: اللي بعده / كرر / ارجع / قف)"
        dictation.kind == DictationStateKind.PAUSED -> "متوقف مؤقتًا"
        dictation.kind == DictationStateKind.DONE -> "خلصنا"
        else -> "جاهز للبدء"
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "إملاء متوسطات ${state.selectedClass?.name ?: "الفصل"}",
            style = MaterialTheme.typography.headlineMedium
        )

        if (state.ttsArabicAvailable == false || !state.settings.ttsEnabled) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            ) {
                Text(
                    if (!state.settings.ttsEnabled) {
                        "النطق مقفول من الإعدادات، فالإملاء بصري: اقرأ البطاقة واستخدم الأزرار."
                    } else {
                        "مفيش صوت عربي على الجهاز، فالإملاء بصري: اقرأ البطاقة واستخدم " +
                            "الأزرار. تقدر تنزّل صوت عربي من إعدادات تحويل النص لكلام في الجهاز."
                    },
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }

        if (state.students.isEmpty()) {
            EmptyMessage("مفيش طلاب في الفصل ده. ضيفهم من قائمة الطلاب الأول.")
            BigButton("افتح قائمة الطلاب") { viewModel.navigate(Screen.Students) }
            return@Column
        }

        // بطاقة ملء الشاشة
        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    statusText,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                if (dictation.kind == DictationStateKind.IDLE) {
                    Text(
                        "هيتقال رقم الطالب واسمه ومتوسطه (÷${state.effectiveDivisor}" +
                            (if (state.divisorOverride != null) " مقسوم يدوي" else " أسبوع مسموح") +
                            ") بالترتيب، وإنت تتحكم بـ«اللي بعده» و«كرر» و«ارجع» و«قف/كمل».",
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (student != null && computedAverage != null) {
                    Text(
                        "رقم ${dictation.index + 1} من ${dictation.total}",
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        student.name,
                        style = MaterialTheme.typography.headlineLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        formatAverageDisplay(
                            computedAverage, state.averageRounding, averageOverride
                        ),
                        style = HugeNumberStyle,
                        color = if (averageOverride != null) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (averageOverride != null) {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ManualAverageBadge()
                            Text(
                                "تنبيه: المتوسط ده معدّل يدويًا، والنطق بالقيمة " +
                                    "اليدوية مش المحسوبة من الدرجات " +
                                    "(${formatAverageDisplay(computedAverage, state.averageRounding)}).",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    Text(
                        "المتوسط (المجموع ÷ ${state.effectiveDivisor}" +
                            (if (state.divisorOverride != null) {
                                " مقسوم يدوي)"
                            } else {
                                " أسبوع مسموح)"
                            }),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    BigOutlinedButton("تعديل متوسط ${student.name} يدويًا") {
                        editingAverage = student
                    }
                    if (averageOverride != null) {
                        BigOutlinedButton("إلغاء التعديل اليدوي") {
                            viewModel.setStudentAverageOverride(student, null)
                        }
                    }
                }
                LinearProgressIndicator(
                    progress = {
                        if (dictation.total <= 0) {
                            0f
                        } else {
                            (dictation.index + 1).toFloat() / dictation.total.toFloat()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 10.dp)
                )
            }
        }

        state.dictationMessage?.let { message ->
            Card(Modifier.fillMaxWidth()) {
                Text(message, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }

        if (!dictation.isActive) {
            BigButton(
                if (dictation.kind == DictationStateKind.DONE) {
                    "ابدأ الإملاء من الأول"
                } else {
                    "ابدأ إملاء المتوسطات"
                }
            ) {
                if (dictation.kind == DictationStateKind.DONE) {
                    viewModel.dictationEvent(DictationEvent.Restart)
                } else {
                    viewModel.startDictation()
                }
            }
        } else {
            // ٥ أزرار تحكم
            BigButton("اللي بعده") { viewModel.dictationEvent(DictationEvent.Next) }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BigOutlinedButton("كرر", modifier = Modifier.weight(1f)) {
                    viewModel.dictationEvent(DictationEvent.Repeat)
                }
                BigOutlinedButton("ارجع", modifier = Modifier.weight(1f)) {
                    viewModel.dictationEvent(DictationEvent.Previous)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (dictation.kind == DictationStateKind.PAUSED) {
                    BigButton("كمل", modifier = Modifier.weight(1f)) {
                        viewModel.dictationEvent(DictationEvent.Resume)
                    }
                } else {
                    BigOutlinedButton("قف", modifier = Modifier.weight(1f)) {
                        viewModel.dictationEvent(DictationEvent.Pause)
                    }
                }
                BigOutlinedButton("إنهاء", modifier = Modifier.weight(1f)) {
                    viewModel.dictationEvent(DictationEvent.Finish)
                }
            }

            // مايك أوامر الإملاء (مغلق أثناء النطق تلقائيًا)
            Button(
                onClick = {
                    if (state.micPermissionGranted != true) {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                enabled = !state.isSpeaking && !state.isTranscribing,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.isRecording) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.secondary
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 80.dp)
                    .pointerInput(state.micPermissionGranted, state.isSpeaking) {
                        if (state.micPermissionGranted == true && !state.isSpeaking) {
                            detectTapGestures(
                                onPress = {
                                    viewModel.startRecording(purposeIsDictation = true)
                                    tryAwaitRelease()
                                    viewModel.stopRecordingAndTranscribe()
                                }
                            )
                        }
                    }
            ) {
                Text(
                    when {
                        state.isSpeaking -> "الميك مقفول أثناء النطق"
                        state.isRecording -> "بيسمع… سيب الزر"
                        state.micPermissionGranted != true -> "فعّل الميكروفون لأوامر صوتية"
                        else -> "اضغط واتكلم: اللي بعده / كرر / قف"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center
                )
            }

            // بديل كيبورد لأوامر الإملاء
            OutlinedTextField(
                value = typedCommand,
                onValueChange = { typedCommand = it },
                label = { Text("أو اكتب أمر إملاء: اللي بعده / كرر / ارجع / قف / كمل / إنهاء") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            BigOutlinedButton("نفّذ أمر الإملاء المكتوب", enabled = typedCommand.isNotBlank()) {
                viewModel.dictationVoiceCommand(typedCommand)
                typedCommand = ""
            }
            Text(
                "أوامر الرصد والمسح والتعديل مرفوضة أثناء الإملاء، عشان مفيش كتابة بالغلط.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }

    editingAverage?.let { target ->
        AverageOverrideDialog(
            student = target,
            computedAverage = state.computedAverageOf(target.id).average,
            divisor = state.effectiveDivisor,
            override = state.averageOverrideOf(target.id),
            rounding = state.averageRounding,
            onConfirm = { value ->
                viewModel.setStudentAverageOverride(target, value)
                editingAverage = null
            },
            onClear = {
                viewModel.setStudentAverageOverride(target, null)
                editingAverage = null
            },
            onDismiss = { editingAverage = null }
        )
    }
}
