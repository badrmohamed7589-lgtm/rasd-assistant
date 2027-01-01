package com.rasd.assistant.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.GradeComponent
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.WeekGrade
import com.rasd.assistant.domain.Student
import com.rasd.assistant.domain.formatGrade
import com.rasd.assistant.domain.roundedAverage
import com.rasd.assistant.domain.formatAverage as formatAverageWithRounding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** زر كبير لا يقل ارتفاعه عن ٦٤dp (استخدام سريع في الفصل). */
@Composable
fun BigButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color? = null,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp),
        colors = if (containerColor != null) {
            ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = contentColor ?: MaterialTheme.colorScheme.onPrimary
            )
        } else {
            ButtonDefaults.buttonColors()
        }
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
fun BigOutlinedButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = modifier.padding(vertical = 8.dp)
    )
}

/** بطاقة رسالة نتيجة أمر: عنوان + تفصيل + خطوة تالية. */
@Composable
fun FeedbackCard(feedback: CommandFeedback, modifier: Modifier = Modifier) {
    val colors = if (feedback.isError) {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        )
    } else {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
    val scale by animateFloatAsState(
        targetValue = 1f, animationSpec = tween(260), label = "feedback-scale"
    )
    AnimatedVisibility(
        visible = true,
        enter = fadeIn(tween(220)) + expandVertically(tween(260)) + scaleIn(tween(260))
    ) {
    Card(modifier = modifier.fillMaxWidth().scale(scale), colors = colors) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(feedback.title, style = MaterialTheme.typography.titleMedium)
            if (feedback.detail.isNotBlank()) {
                Text(feedback.detail, style = MaterialTheme.typography.bodyLarge)
            }
            if (feedback.nextStep.isNotBlank()) {
                Text(
                    "الخطوة الجاية: ${feedback.nextStep}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
    }
}

/**
 * شريط تأكيد مرئي قبل أي حفظ/تعديل/مسح: الوصف + أيوه/لأ كبار.
 * التأكيد الصوتي (قول «أيوه»/«لأ») يمر بنفس دوال ViewModel.
 */
@Composable
fun ConfirmationBar(
    pending: PendingAction,
    onConfirm: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        )
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("تأكيد قبل التنفيذ", style = MaterialTheme.typography.titleMedium)
            Text(pending.description, style = MaterialTheme.typography.bodyLarge)
            Text(
                "قول «أيوه» أو اضغط أيوه للحفظ، و«لأ» للإلغاء. مفيش حاجة اتحفظت لسه.",
                style = MaterialTheme.typography.bodyMedium
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigButton(
                    text = if (pending.isDelete) "أيوه، امسح" else "أيوه، احفظ",
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    containerColor = if (pending.isDelete) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
                BigOutlinedButton(
                    text = "لأ، إلغاء",
                    onClick = onReject,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun EmptyMessage(text: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth()) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp)
        )
    }
}

/** وصف عربي لحالة درجة. */
fun gradeStateText(state: GradeState): String = when (state) {
    is GradeState.Recorded -> formatGrade(state.value)
    GradeState.Absent -> "غائب (غ)"
    GradeState.Unrecorded -> "غير مرصود (—)"
    GradeState.Deleted -> "ممسوح (—)"
}

/** خانة واحدة بصورتها الكاملة: «تقييم أسبوعي 15 من 20» أو «كراس واجب — من 10». */
fun componentText(component: GradeComponent, value: Double?): String =
    "${component.arabicName} ${value?.let { formatGrade(it) } ?: "—"} " +
        "من ${formatGrade(component.maxScore)}"

/** الخانات الثلاث ومجموعها: «تقييم 15/20 • واجب 10/10 • مواظبة —/10 = مجموع 25/40». */
fun componentsText(components: ComponentScores): String =
    GradeComponent.entries.joinToString(" • ") { component ->
        "${component.shortName} " +
            "${components[component]?.let { formatGrade(it) } ?: "—"}/" +
            formatGrade(component.maxScore)
    } + " = مجموع ${formatGrade(components.total)}/" +
        formatGrade(GradeComponent.TOTAL_MAX_SCORE)

/**
 * وصف أسبوع كامل بخاناته ومجموعه للتأكيد والاسترجاع والسلة والسجل:
 * غياب/مسح/غير مرصود كما هي، والمجموع القديم بلا خانات يُعلَّم صراحة
 * ولا يُوزَّع على الخانات تخمينًا.
 */
fun weekGradeText(weekGrade: WeekGrade): String = when {
    weekGrade.isDeleted ->
        "ممسوح (كان: ${weekGradeText(weekGrade.copy(isDeleted = false))})"
    weekGrade.isAbsent -> "غائب (غ)"
    weekGrade.isLegacyTotalOnly ->
        "مجموع ${formatGrade(weekGrade.effectiveValue)}/" +
            "${formatGrade(GradeComponent.TOTAL_MAX_SCORE)} بلا خانات"
    !weekGrade.components.isEmpty -> componentsText(weekGrade.components)
    else -> "غير مرصود (—)"
}

/** اسم طريقة تقريب المتوسط كما تظهر في الإعدادات. */
fun averageRoundingLabel(rounding: AverageRounding): String = when (rounding) {
    AverageRounding.EXACT -> "دقيق"
    AverageRounding.HALF -> "أقرب نص"
    AverageRounding.INTEGER -> "صحيح"
}

/**
 * عرض متوسط بطريقة التقريب المختارة (domain.formatAverage):
 * دقيق بمنزلتين، نص/صحيح بلا كسور زائدة، واليدوي مميز بعلامة «*».
 * التقريب للعرض فقط ولا يمس القيمة المحسوبة أو المخزنة.
 */
fun formatAverageDisplay(
    computed: Double,
    rounding: AverageRounding,
    override: Double? = null
): String = formatAverageWithRounding(computed, rounding, override)

/** قيمة المتوسط بعد تقريب النطق، لتغذية ArabicNumbers.speakAverage. */
fun spokenAverageValue(value: Double, rounding: AverageRounding): Double =
    roundedAverage(value, rounding)

/** شارة «معدّل يدويًا» بلون مختلف عن المتوسط المحسوب. */
@Composable
fun ManualAverageBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(
                MaterialTheme.colorScheme.tertiaryContainer,
                RoundedCornerShape(50)
            )
            .padding(horizontal = 10.dp, vertical = 3.dp)
    ) {
        Text(
            "معدّل يدويًا",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            fontWeight = FontWeight.Bold
        )
    }
}

/** تحويل أرقام عربية/فاصلة عربية لصورة قابلة للتحليل الرقمي. */
fun normalizeNumberText(text: String): String = text.trim()
    .map { ch -> if (ch in '٠'..'٩') '0' + (ch - '٠') else ch }
    .joinToString("")
    .replace('٫', '.')
    .replace(',', '.')

/**
 * حوار تعديل متوسط طالب يدويًا (override): قيمة + تأكيد صريح،
 * وزر «إلغاء التعديل اليدوي» للعودة للمحسوب إن كان معدّلًا أصلًا.
 * الحفظ والتسجيل في EditLog عبر RasdViewModel.setStudentAverageOverride.
 */
@Composable
fun AverageOverrideDialog(
    student: Student,
    computedAverage: Double,
    divisor: Int,
    override: Double?,
    rounding: AverageRounding,
    onConfirm: (Double) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    var valueText by remember(student.id, override) {
        mutableStateOf(formatAverage(override ?: computedAverage))
    }
    var errorText by remember(student.id) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل متوسط ${student.name} يدويًا") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "المحسوب من الدرجات حاليًا: " +
                        "${formatAverageDisplay(computedAverage, rounding)} " +
                        "(المجموع ÷ $divisor)." +
                        if (override != null) {
                            " المعروض دلوقتي يدويًا: " +
                                formatAverageDisplay(computedAverage, rounding, override) + "."
                        } else {
                            ""
                        },
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = valueText,
                    onValueChange = {
                        valueText = it
                        errorText = null
                    },
                    label = { Text("المتوسط اليدوي") },
                    singleLine = true,
                    isError = errorText != null,
                    supportingText = errorText?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "القيمة دي هتسبق المحسوب في الجدول والإملاء والتصدير، " +
                        "مميزة بشارة «معدّل يدويًا»، وبتتسجل في سجل التعديلات. " +
                        "الدرجات نفسها مش هتتغير.",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (override != null) {
                    BigOutlinedButton("إلغاء التعديل اليدوي والرجوع للمحسوب") {
                        onClear()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val value = normalizeNumberText(valueText).toDoubleOrNull()
                when {
                    value == null || !value.isFinite() ->
                        errorText = "اكتب رقم صحيح، زي 18 أو 18.5"
                    value < 0.0 ->
                        errorText = "المتوسط اليدوي لا يمكن يكون سالب"
                    else -> onConfirm(value)
                }
            }) { Text("تأكيد التعديل") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

/** تنسيق رقم عام (نهاية عظمى/سرعة) برقمين عشريين كحد أقصى بلا أصفار زائدة. */
fun formatAverage(value: Double): String {
    val rounded = Math.round(value * 100.0) / 100.0
    return if (rounded == rounded.toLong().toDouble()) {
        rounded.toLong().toString()
    } else {
        String.format(Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
    }
}

fun formatDateTime(millis: Long): String =
    SimpleDateFormat("yyyy/MM/dd HH:mm", Locale("ar", "EG")).format(Date(millis))

/** أيام متبقية قبل الحذف النهائي من السلة. */
fun daysLeft(expiresAtMillis: Long, nowMillis: Long = System.currentTimeMillis()): Long {
    val diff = expiresAtMillis - nowMillis
    return if (diff <= 0) 0 else (diff + 86_399_999L) / 86_400_000L
}

@Composable
fun VerticalSpace(height: Int = 12) {
    Spacer(Modifier.height(height.dp))
}

val HugeNumberStyle
    @Composable get() = MaterialTheme.typography.headlineLarge.copy(fontSize = 72.sp, lineHeight = 84.sp)
