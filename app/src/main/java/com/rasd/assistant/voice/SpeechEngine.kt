package com.rasd.assistant.voice

/**
 * نتيجة محاولة تحويل صوت إلى نص.
 *
 * ملحوظة عقد مهمة: [Success.text] نص خام من محرك التعرف، وليس درجة صالحة.
 * لا يُكتب في الكشف إلا بعد تحقق مسار domain (رقم ضمن النهاية العظمى /
 * «غائب» / «مرصود» / «امسح»)؛ أي نص آخر يعني إعادة طلب الإملاء.
 */
sealed interface SpeechResult {
    data class Success(val text: String, val engineId: String) : SpeechResult
    data class Failure(val reason: String) : SpeechResult

    /** المحرك لا يحوّل صوتًا (مسار الكيبورد): على الواجهة عرض إدخال يدوي مكافئ. */
    data object NeedsManualInput : SpeechResult
}

/**
 * واجهة محرك الكلام القابلة للاستبدال.
 *
 * التنفيذان الحاليان: [WhisperEngine] (صوت أوفلاين) و[KeyboardSpeechEngine]
 * (إدخال يدوي مكافئ تمامًا في النتيجة: نفس التحقق اللاحق ونفس الكتابة في
 * الكشف). أي محرك مستقبلي (مثلًا Vosk) يدخل من هنا دون لمس domain/ui.
 *
 * [transcribe] دالة حاجبة قد تستغرق ثوانيَ: تُستدعى من خيط خلفي فقط.
 */
interface SpeechEngine : AutoCloseable {
    val engineId: String

    /** هل يحتاج هذا المحرك تسجيلًا صوتيًا أصلًا؟ الكيبورد: لا. */
    val requiresAudio: Boolean

    val isAvailable: Boolean

    /**
     * @param pcm عينات float في [-1, 1] أحادية القناة.
     * @param sampleRate يجب أن يكون 16000 لمحرك whisper؛ غيره يُرفض لا يُحوَّل ضمنيًا.
     */
    fun transcribe(pcm: FloatArray, sampleRate: Int): SpeechResult

    override fun close()
}

/**
 * مسار الكيبورد المكافئ: لا ميكروفون ولا موديل، والواجهة تعرض لوحة أرقام
 * وأزرار «غائب/مرصود/امسح» تدخل إلى نفس خط التحقق والكتابة.
 * يفيد عند رفض إذن الميكروفون، أو ضوضاء الفصل، أو جهاز لا يشغّل الموديل.
 */
class KeyboardSpeechEngine : SpeechEngine {
    override val engineId: String = "keyboard"
    override val requiresAudio: Boolean = false
    override val isAvailable: Boolean = true

    override fun transcribe(pcm: FloatArray, sampleRate: Int): SpeechResult =
        SpeechResult.NeedsManualInput

    override fun close() = Unit
}
