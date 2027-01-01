package com.rasd.assistant.domain

enum class DictationStateKind { IDLE, SPEAKING, LISTENING, PAUSED, DONE }

/**
 * حالة إملاء المتوسطات: IDLE ← SPEAKING ← LISTENING ← (SPEAKING|PAUSED|DONE).
 * [index] موضع الطالب الحالي في ترتيب الكشف، و[total] عدد طلاب الفصل.
 */
data class DictationState(
    val kind: DictationStateKind = DictationStateKind.IDLE,
    val index: Int = 0,
    val total: Int = 0
) {
    val isActive: Boolean
        get() = kind == DictationStateKind.SPEAKING ||
            kind == DictationStateKind.LISTENING ||
            kind == DictationStateKind.PAUSED
}

sealed class DictationEvent {
    data class Start(val total: Int) : DictationEvent()
    object SpeechFinished : DictationEvent()
    object Next : DictationEvent()       // اللي بعده
    object Repeat : DictationEvent()     // كرر
    object Previous : DictationEvent()   // ارجع
    object Pause : DictationEvent()      // قف
    object Resume : DictationEvent()     // كمل
    object Finish : DictationEvent()     // إنهاء
    object Restart : DictationEvent()    // من الأول
    object Silence : DictationEvent()    // صمت: لا انتقال تلقائي أبدًا

    /** أمر رصد/مسح/تعديل أثناء الإملاء: مرفوض بصفر كتابات. */
    data class Forbidden(val commandText: String) : DictationEvent()
}

enum class DictationEffect {
    /** انطق اسم/متوسط الطالب عند index الحالي في الحالة الجديدة. */
    SPEAK_CURRENT,
    STOP_SPEAKING,
    FINISHED,
    NONE
}

data class DictationTransition(
    val state: DictationState,
    val effect: DictationEffect,
    val accepted: Boolean,
    val reason: String? = null
)

/**
 * آلة حالة نقية لإملاء المتوسطات. لا صوت ولا كتابة هنا: ترجع حالة جديدة وأثرًا
 * تنفّذه الطبقة الأعلى. الأوامر المقبولة حصريًا أثناء الإملاء:
 * اللي بعده/كرر/ارجع/قف/كمل/إنهاء/من الأول. أي أمر رصد أو مسح أو تعديل
 * يُرفض والحالة كما هي، فلا تحدث أي كتابة.
 */
object DictationMachine {

    fun transition(state: DictationState, event: DictationEvent): DictationTransition {
        fun reject(reason: String) =
            DictationTransition(state, DictationEffect.NONE, accepted = false, reason = reason)

        fun go(kind: DictationStateKind, index: Int, effect: DictationEffect) =
            DictationTransition(
                state.copy(kind = kind, index = index), effect, accepted = true
            )

        return when (event) {
            is DictationEvent.Start -> when {
                state.isActive -> reject("الإملاء جارٍ بالفعل؛ استخدم «من الأول» للإعادة")
                event.total <= 0 -> DictationTransition(
                    DictationState(DictationStateKind.DONE, 0, 0),
                    DictationEffect.FINISHED, accepted = true
                )
                else -> DictationTransition(
                    DictationState(DictationStateKind.SPEAKING, 0, event.total),
                    DictationEffect.SPEAK_CURRENT, accepted = true
                )
            }

            DictationEvent.SpeechFinished ->
                if (state.kind == DictationStateKind.SPEAKING) {
                    go(DictationStateKind.LISTENING, state.index, DictationEffect.NONE)
                } else reject("لا نطق جارٍ")

            DictationEvent.Next -> when (state.kind) {
                DictationStateKind.SPEAKING, DictationStateKind.LISTENING ->
                    if (state.index < state.total - 1) {
                        go(DictationStateKind.SPEAKING, state.index + 1, DictationEffect.SPEAK_CURRENT)
                    } else {
                        go(DictationStateKind.DONE, state.index, DictationEffect.FINISHED)
                    }
                else -> reject("«اللي بعده» غير متاح الآن")
            }

            DictationEvent.Repeat -> when (state.kind) {
                DictationStateKind.SPEAKING, DictationStateKind.LISTENING,
                DictationStateKind.PAUSED ->
                    go(DictationStateKind.SPEAKING, state.index, DictationEffect.SPEAK_CURRENT)
                else -> reject("لا طالب حالي لتكراره")
            }

            DictationEvent.Previous -> when (state.kind) {
                DictationStateKind.SPEAKING, DictationStateKind.LISTENING ->
                    // عند أول طالب: البقاء عنده وإعادة نطقه، لا خروج عن الحدود
                    go(
                        DictationStateKind.SPEAKING,
                        maxOf(0, state.index - 1),
                        DictationEffect.SPEAK_CURRENT
                    )
                else -> reject("«ارجع» غير متاح الآن")
            }

            DictationEvent.Pause -> when (state.kind) {
                DictationStateKind.SPEAKING, DictationStateKind.LISTENING ->
                    go(DictationStateKind.PAUSED, state.index, DictationEffect.STOP_SPEAKING)
                else -> reject("لا إملاء جارٍ لإيقافه")
            }

            DictationEvent.Resume ->
                if (state.kind == DictationStateKind.PAUSED) {
                    // استئناف بإعادة نطق الطالب الحالي حتى لا يضيع الموضع
                    go(DictationStateKind.SPEAKING, state.index, DictationEffect.SPEAK_CURRENT)
                } else reject("الإملاء ليس متوقفًا")

            DictationEvent.Finish ->
                if (state.isActive) {
                    go(DictationStateKind.DONE, state.index, DictationEffect.FINISHED)
                } else reject("لا إملاء جارٍ لإنهائه")

            DictationEvent.Restart -> when {
                state.total > 0 && state.kind != DictationStateKind.IDLE ->
                    go(DictationStateKind.SPEAKING, 0, DictationEffect.SPEAK_CURRENT)
                else -> reject("لا إملاء سابق لإعادته من الأول")
            }

            // الصمت لا ينقل الحالة أبدًا: المعلم وحده يقرر الانتقال.
            DictationEvent.Silence -> reject("صمت: لا انتقال تلقائي")

            is DictationEvent.Forbidden ->
                reject("أوامر الرصد والمسح والتعديل مرفوضة أثناء إملاء المتوسطات")
        }
    }

    private val forbiddenVerbs = setOf(
        "سجل", "رصد", "امسح", "احذف", "شيل", "عدل", "غير", "صحح", "خليها"
    )

    /**
     * تحويل نص منطوق أثناء الإملاء إلى حدث، أو null إن لم يكن أمر إملاء معروفًا
     * (تتجاهله الطبقة الأعلى كصمت/ضوضاء). أوامر الرصد والمسح والتعديل ترجع
     * [DictationEvent.Forbidden] لتُرفض صراحة لا لتُبتلع بصمت.
     */
    fun parseCommand(text: String): DictationEvent? {
        val tokens = ArabicText.tokens(text)
        if (tokens.isEmpty()) return null
        val joined = tokens.joinToString(" ")
        return when {
            tokens.first() in forbiddenVerbs -> DictationEvent.Forbidden(text)
            joined == "اللي بعده" || joined == "التالي" || joined == "بعده" ||
                joined == "اللي بعدها" -> DictationEvent.Next
            joined == "كرر" || joined == "عيد" || joined == "كررها" -> DictationEvent.Repeat
            joined == "ارجع" || joined == "اللي قبله" || joined == "السابق" ||
                joined == "رجع" -> DictationEvent.Previous
            joined == "قف" || joined == "وقف" || joined == "استني" ||
                joined == "استنى" -> DictationEvent.Pause
            joined == "كمل" || joined == "كمل من مكانك" -> DictationEvent.Resume
            joined == "انهاء" || joined == "انها" || joined == "خلصنا" || joined == "انتهينا" -> DictationEvent.Finish
            joined == "من الاول" || joined == "ابدا من الاول" ||
                joined == "ابدأ من الأول" -> DictationEvent.Restart
            else -> null
        }
    }
}
