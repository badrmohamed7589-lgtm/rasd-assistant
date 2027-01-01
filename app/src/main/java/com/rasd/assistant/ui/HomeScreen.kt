package com.rasd.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * الرئيسية: اختيار فصل من ٣ + أسبوع حالي + أزرار كبيرة (≥٦٤dp).
 * كل زر صوتي له بديل كيبورد داخل شاشته.
 */
@Composable
fun HomeScreen(state: UiState, viewModel: RasdViewModel) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("مساعد الرصد الصوتي", style = MaterialTheme.typography.headlineLarge)
        Text(
            "رصد درجات بالصوت العربي، أوفلاين بالكامل. " +
                "النهاية العظمى ${formatAverage(state.maxScore)}، " +
                "المتوسط ÷ ${state.effectiveDivisor}" +
                (if (state.divisorOverride != null) {
                    " (مقسوم يدوي من الإعدادات)."
                } else {
                    " أسبوع مسموح."
                }),
            style = MaterialTheme.typography.bodyLarge
        )

        SectionTitle("الفصل")
        if (state.classes.isEmpty()) {
            EmptyMessage("جاري تجهيز الفصول… لو طولت، اقفل التطبيق وافتحه تاني.")
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.classes.forEach { classInfo ->
                    FilterChip(
                        selected = classInfo.id == state.selectedClassId,
                        onClick = { viewModel.selectClass(classInfo.id) },
                        label = {
                            Text(
                                classInfo.name,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(vertical = 10.dp)
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        Text(
            "طلاب الفصل الحالي: ${state.students.size}",
            style = MaterialTheme.typography.bodyMedium
        )

        SectionTitle("الأسبوع الحالي: ${state.currentWeek}")
        // أسابيع الرصد المسموحة بس (قابلة للتعديل من الإعدادات)، في صفوف من ٤.
        state.allowedWeeks.chunked(4).forEach { rowWeeks ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowWeeks.forEach { week ->
                    FilterChip(
                        selected = week == state.currentWeek,
                        onClick = { viewModel.setCurrentWeek(week) },
                        label = {
                            Text(
                                "أسبوع $week",
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        SectionTitle("اعمل إيه؟")
        BigButton("اتكلم واعمل أي حاجة بالصوت") {
            viewModel.navigate(Screen.Voice(VoiceMode.GENERAL))
        }
        BigButton("تسجيل درجة بالصوت") {
            viewModel.navigate(Screen.Voice(VoiceMode.RECORD))
        }
        BigButton("استرجاع درجة") {
            viewModel.navigate(Screen.Voice(VoiceMode.RETRIEVE))
        }
        BigButton("متوسط طالب") {
            viewModel.navigate(Screen.Voice(VoiceMode.AVERAGE))
        }
        BigButton("إملاء المتوسطات") {
            viewModel.navigate(Screen.Dictation)
        }
        BigOutlinedButton("قائمة الطلاب") { viewModel.navigate(Screen.Students) }
        BigOutlinedButton("جدول الدرجات (خانات يدوي)") {
            viewModel.navigate(Screen.GradesGrid)
        }
        BigOutlinedButton("استيراد أسماء ودرجات من Excel/CSV") {
            viewModel.navigate(Screen.Import)
        }
        BigOutlinedButton("أسماء من صورة سجل") {
            viewModel.navigate(Screen.PhotoNames)
        }
        BigOutlinedButton("تصدير وتقارير") { viewModel.navigate(Screen.Export) }
        BigOutlinedButton("سلة المحذوفات") { viewModel.navigate(Screen.Trash) }
        BigOutlinedButton("سجل التعديلات") { viewModel.navigate(Screen.EditLog) }
        BigOutlinedButton("الإعدادات") { viewModel.navigate(Screen.Settings) }

        Card(Modifier.fillMaxWidth()) {
            Text(
                "أمان البيانات: مفيش حفظ أو تعديل أو مسح من غير تأكيد «أيوه»، " +
                    "والتراجع متاح ٣٠ ثانية، والمحذوف بيقعد في السلة ٣٠ يوم.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}
