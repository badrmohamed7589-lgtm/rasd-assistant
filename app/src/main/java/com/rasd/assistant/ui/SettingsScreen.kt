package com.rasd.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.ClassConfig

/**
 * الإعدادات: نهاية عظمى (افتراضي ٤٠)، أسبوع حالي، أسابيع مسموحة،
 * مقسوم عليه مستقل عنها (تلقائي افتراضيًا أو يدوي)، طريقة تقريب
 * عرض/نطق المتوسط، سرعة إملاء، TTS. الحفظ صريح بزر، مع تحقق قبله
 * (إضافة/حذف الأسابيع فوري كما كان).
 */
@Composable
fun SettingsScreen(state: UiState, viewModel: RasdViewModel) {
    var maxScoreText by remember(state.settings.maxScore) {
        mutableStateOf(formatAverage(state.settings.maxScore))
    }
    var maxScoreError by remember { mutableStateOf<String?>(null) }
    var dictationSpeed by remember(state.settings.dictationSpeed) {
        mutableStateOf(state.settings.dictationSpeed)
    }
    var ttsRate by remember(state.settings.ttsRate) {
        mutableStateOf(state.settings.ttsRate)
    }
    var ttsEnabled by remember(state.settings.ttsEnabled) {
        mutableStateOf(state.settings.ttsEnabled)
    }
    // المقسوم عليه: مفتاح تلقائي مفعّل افتراضيًا (= عدد الأسابيع المسموحة)،
    // وإيقافه يفعّل قيمة يدوية موجبة مستقلة عن قائمة الأسابيع.
    var divisorAuto by remember(state.divisorOverride) {
        mutableStateOf(state.divisorOverride == null)
    }
    var divisorText by remember(state.divisorOverride) {
        mutableStateOf(state.divisorOverride?.toString() ?: "")
    }
    var divisorError by remember { mutableStateOf<String?>(null) }
    var rounding by remember(state.averageRounding) {
        mutableStateOf(state.averageRounding)
    }
    var newWeekText by remember { mutableStateOf("") }
    var newWeekError by remember { mutableStateOf<String?>(null) }
    var weekToDelete by remember { mutableStateOf<Int?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("الإعدادات", style = MaterialTheme.typography.headlineMedium)

        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("النهاية العظمى للدرجة", style = MaterialTheme.typography.titleMedium)
                Text(
                    "الافتراضي ${formatAverage(ClassConfig.DEFAULT_MAX_SCORE)}. " +
                        "أي درجة أكبر منها بتترفض، من غير قص ولا تقريب.",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = maxScoreText,
                    onValueChange = {
                        maxScoreText = it
                        maxScoreError = null
                    },
                    label = { Text("النهاية العظمى") },
                    singleLine = true,
                    isError = maxScoreError != null,
                    supportingText = maxScoreError?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "الأسبوع الحالي: ${state.currentWeek}",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "بيتستخدم في التسجيل لما الأمر ميقولش أسبوع. " +
                        "التعديل والمسح لازم يتقال فيهم الأسبوع صراحة.",
                    style = MaterialTheme.typography.bodyMedium
                )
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
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "الأسابيع المسموح الرصد فيها (${state.allowedWeeks.size} أسبوع)",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "حذف أسبوع له درجات: الدرجات بتفضل محفوظة وتُستبعد من " +
                        "المتوسط والتصدير، وترجع لو ضفت الأسبوع تاني. الافتراضي: " +
                        "2، 3، 4، 5، 7، 8، 9، 10، 11، 13، 14، 15. " +
                        if (state.divisorOverride != null) {
                            "المقسوم عليه يدوي ÷${state.effectiveDivisor} ومش هيتأثر " +
                                "بتغيير القائمة دي."
                        } else {
                            "المقسوم عليه تلقائي: المتوسط ÷${state.allowedWeeks.size} " +
                                "(عدد الأسابيع دي) وبيتغير معاها."
                        },
                    style = MaterialTheme.typography.bodyMedium
                )
                state.allowedWeeks.chunked(3).forEach { rowWeeks ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowWeeks.forEach { week ->
                            val gradeCount = state.weekGradeCount(week)
                            FilterChip(
                                selected = week == state.currentWeek,
                                onClick = {
                                    if (gradeCount > 0) {
                                        weekToDelete = week
                                    } else {
                                        viewModel.removeAllowedWeek(week)
                                    }
                                },
                                label = {
                                    Text(
                                        "أسبوع $week ✕" +
                                            if (gradeCount > 0) " ($gradeCount درجة)" else "",
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(3 - rowWeeks.size) {
                            androidx.compose.foundation.layout.Spacer(
                                Modifier.weight(1f)
                            )
                        }
                    }
                }
                Text(
                    "اضغط على أسبوع لحذفه من المسموحة (هيظهر تنبيه لو له درجات).",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = newWeekText,
                    onValueChange = {
                        newWeekText = it
                        newWeekError = null
                    },
                    label = { Text("رقم أسبوع للإضافة (١–٥٢)") },
                    singleLine = true,
                    isError = newWeekError != null,
                    supportingText = newWeekError?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                BigButton("ضيف الأسبوع", enabled = newWeekText.isNotBlank()) {
                    val week = newWeekText.trim()
                        .map { ch -> if (ch in '٠'..'٩') '0' + (ch - '٠') else ch }
                        .joinToString("").toIntOrNull()
                    when {
                        week == null || week !in 1..52 ->
                            newWeekError = "اكتب رقم أسبوع من ١ لحد ٥٢"
                        week in state.allowedWeeks ->
                            newWeekError = "الأسبوع $week مسموح أصلًا"
                        else -> {
                            viewModel.addAllowedWeek(week)
                            newWeekText = ""
                        }
                    }
                }
                BigOutlinedButton("رجّع الأسابيع للافتراضي") {
                    viewModel.resetAllowedWeeks()
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "المقسوم عليه في المتوسط (÷${state.effectiveDivisor} حاليًا)",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "مستقل عن قائمة الأسابيع: التلقائي بيتبع عدد الأسابيع " +
                        "المسموحة (${state.allowedWeeks.size} دلوقتي)، واليدوي " +
                        "قيمة ثابتة مهما اتغيرت القائمة. بيطبق على الجدول " +
                        "والإملاء والتصدير.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "تلقائي (عدد الأسابيع المسموحة)",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Switch(
                        checked = divisorAuto,
                        onCheckedChange = {
                            divisorAuto = it
                            divisorError = null
                        }
                    )
                }
                OutlinedTextField(
                    value = divisorText,
                    onValueChange = {
                        divisorText = it
                        divisorError = null
                    },
                    label = { Text("المقسوم عليه اليدوي") },
                    singleLine = true,
                    enabled = !divisorAuto,
                    isError = divisorError != null,
                    supportingText = divisorError?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    if (divisorAuto) {
                        "بعد الحفظ: المتوسط = المجموع ÷ ${state.allowedWeeks.size} " +
                            "وبيتحدث لوحده مع تغيير الأسابيع."
                    } else {
                        "بعد الحفظ: المتوسط = المجموع ÷ القيمة اليدوية، " +
                            "ومش هيتغير بتغيير الأسابيع."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "تقريب عرض ونطق المتوسط",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "للعرض والنطق بس، والقيمة المحسوبة والمخزنة مش بتتغير. " +
                        "مثال 18.25 هيظهر ويتنطق: " +
                        formatAverageDisplay(18.25, rounding) + ".",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AverageRounding.entries.forEach { option ->
                        FilterChip(
                            selected = rounding == option,
                            onClick = { rounding = option },
                            label = {
                                Text(
                                    averageRoundingLabel(option),
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("إملاء المتوسطات والنطق (TTS)", style = MaterialTheme.typography.titleMedium)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("النطق العربي مفعّل", style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = ttsEnabled, onCheckedChange = { ttsEnabled = it })
                }
                Text(
                    when (state.ttsArabicAvailable) {
                        true -> "الصوت العربي متاح على الجهاز."
                        false -> "مفيش صوت عربي على الجهاز؛ الإملاء هيكون بصري " +
                            "لحد ما تنزّل صوت عربي من إعدادات تحويل النص لكلام."
                        null -> "جاري فحص الصوت العربي على الجهاز…"
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "سرعة الإملاء: ${formatAverage(dictationSpeed.toDouble())}×",
                    style = MaterialTheme.typography.bodyLarge
                )
                Slider(
                    value = dictationSpeed,
                    onValueChange = { dictationSpeed = it },
                    valueRange = 0.5f..1.5f,
                    steps = 9
                )
                Text(
                    "سرعة نطق التأكيدات: ${formatAverage(ttsRate.toDouble())}×",
                    style = MaterialTheme.typography.bodyLarge
                )
                Slider(
                    value = ttsRate,
                    onValueChange = { ttsRate = it },
                    valueRange = 0.5f..2.0f,
                    steps = 14
                )
            }
        }

        BigButton("احفظ الإعدادات") {
            val maxScore = normalizeNumberText(maxScoreText).toDoubleOrNull()
            val manualDivisor = if (divisorAuto) {
                null
            } else {
                normalizeNumberText(divisorText).toIntOrNull()
            }
            when {
                maxScore == null || maxScore <= 0.0 ->
                    maxScoreError = "اكتب نهاية عظمى أكبر من صفر، زي 40"
                !divisorAuto && (manualDivisor == null || manualDivisor <= 0) ->
                    divisorError = "اكتب مقسوم عليه يدوي أكبر من صفر، زي 12، " +
                        "أو فعّل التلقائي"
                else -> viewModel.saveSettings(
                    state.settings.copy(
                        maxScore = maxScore,
                        dictationSpeed = dictationSpeed,
                        ttsRate = ttsRate,
                        ttsEnabled = ttsEnabled
                    ),
                    divisorOverride = manualDivisor,
                    averageRounding = rounding
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Text(
                "التطبيق أوفلاين بالكامل: مفيش إنترنت، والدرجات على الجهاز بس. " +
                    "اعمل نسخة احتياطية من شاشة التصدير كل فترة.",
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }

    weekToDelete?.let { week ->
        val gradeCount = state.weekGradeCount(week)
        AlertDialog(
            onDismissRequest = { weekToDelete = null },
            title = { Text("حذف الأسبوع $week من المسموحة؟") },
            text = {
                Text(
                    "الأسبوع ده له $gradeCount درجة مرصودة. الدرجات مش هتتمسح: " +
                        "هتفضل محفوظة وتُستبعد من المتوسط والتصدير ما دام الأسبوع " +
                        "غير مسموح، وترجع تظهر لو ضفته تاني. " +
                        if (state.divisorOverride != null) {
                            "المقسوم عليه اليدوي ÷${state.effectiveDivisor} ثابت " +
                                "ومش هيتغير."
                        } else {
                            "المتوسط هيبقى ÷${state.allowedWeeks.size - 1} " +
                                "(عدد الأسابيع بعد الحذف)."
                        }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeAllowedWeek(week)
                    weekToDelete = null
                }) { Text("أيوه، احذف من المسموحة") }
            },
            dismissButton = {
                TextButton(onClick = { weekToDelete = null }) { Text("لأ، خليه") }
            }
        )
    }
}
