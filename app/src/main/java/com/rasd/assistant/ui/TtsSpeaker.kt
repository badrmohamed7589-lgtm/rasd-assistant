package com.rasd.assistant.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * ناطق عربي عبر TextToSpeech النظامي (أوفلاين إن توفر صوت عربي على الجهاز).
 * - تفضيل ar-EG ثم ar عامة.
 * - إن غاب الصوت العربي: [isArabicAvailable]=false والواجهة تعرض بديلًا بصريًا،
 *   و[speak] ينادي onDone فورًا حتى لا تتعطل آلة الإملاء.
 * - watchdog: من ينادي مسؤول عن مهلة احتياطية إن لم يصل onDone (في ViewModel)،
 *   وهنا نضمن نداء onDone مرة واحدة فقط لكل نطق (done/error/stop).
 */
class TtsSpeaker(context: Context) {

    @Volatile
    var isArabicAvailable: Boolean? = null
        private set

    @Volatile
    private var ready = false

    @Volatile
    private var pendingOnDone: (() -> Unit)? = null

    private val utteranceSeq = AtomicInteger(0)

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            isArabicAvailable = selectArabicVoice()
        } else {
            ready = false
            isArabicAvailable = false
        }
        onReadyChanged?.invoke(isArabicAvailable)
    }

    /** يُستدعى عند اكتمال التهيئة (قد يكون على خيط آخر). */
    var onReadyChanged: ((Boolean?) -> Unit)? = null

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = finishOnce()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finishOnce()
            override fun onError(utteranceId: String?, errorCode: Int) = finishOnce()
        })
    }

    private fun selectArabicVoice(): Boolean {
        // ar-EG أولًا (مصري)، ثم أي ar.
        val candidates = listOf(Locale("ar", "EG"), Locale("ar"))
        for (locale in candidates) {
            val result = tts.setLanguage(locale)
            if (result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                // تأكد أن الصوت المختار عربي فعلًا لا بديل بلغة أخرى.
                val voiceLocale = tts.voice?.locale
                if (voiceLocale == null || voiceLocale.language == "ar") return true
            }
        }
        return false
    }

    /**
     * نطق [text] بسرعة [rate]. [onDone] يُنادى مرة واحدة عند الانتهاء/الخطأ/الإيقاف،
     * أو فورًا إن لم يتوفر صوت عربي (بديل بصري في الواجهة).
     * @return true إن بدأ نطق فعلي.
     */
    fun speak(text: String, rate: Float = 1.0f, onDone: () -> Unit = {}): Boolean {
        if (!ready || isArabicAvailable != true || text.isBlank()) {
            onDone()
            return false
        }
        pendingOnDone = onDone
        tts.setSpeechRate(rate.coerceIn(0.5f, 2.0f))
        val id = "rasd-${utteranceSeq.incrementAndGet()}"
        val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        if (result != TextToSpeech.SUCCESS) {
            finishOnce()
            return false
        }
        return true
    }

    /** إيقاف فوري؛ ينادي onDone المعلّق حتى لا تعلق الحالة. */
    fun stop() {
        if (ready) tts.stop()
        finishOnce()
    }

    fun shutdown() {
        pendingOnDone = null
        tts.stop()
        tts.shutdown()
    }

    private fun finishOnce() {
        val callback = pendingOnDone
        pendingOnDone = null
        callback?.invoke()
    }
}
