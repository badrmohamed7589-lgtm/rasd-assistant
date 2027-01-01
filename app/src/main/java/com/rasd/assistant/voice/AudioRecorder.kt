package com.rasd.assistant.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt

/**
 * مسجل push-to-talk: ‏16kHz mono PCM16 يتحول إلى FloatArray في [-1, 1]
 * بالصيغة التي يتوقعها whisper.cpp.
 *
 * الاستخدام مع آلة حالة الإملاء (PLAN.md §4): [start] عند دخول LISTENING
 * (بعد انتهاء TTS، half-duplex)، و[stop] عند إفلات الزر أو كشف الصمت أو
 * انتهاء نافذة 6 ثوانٍ، و[cancel] عند PAUSED حتى لا يُحوَّل تسجيل جزئي.
 *
 * يتطلب إذن RECORD_AUDIO ممنوحًا قبل [start]؛ طلب الإذن مسؤولية الواجهة.
 * [onLevel] يُستدعى من خيط التسجيل: على الواجهة التحويل لخيطها بنفسها.
 */
class AudioRecorder(
    context: Context,
    private val maxDurationMs: Int = DEFAULT_MAX_DURATION_MS,
) {
    private val appContext = context.applicationContext

    @Volatile
    private var recording = false
    private var recordThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var samples: FloatArray = FloatArray(0)
    private var sampleCount = 0

    val isRecording: Boolean get() = recording

    fun hasPermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * بدء التسجيل. لا يفعل شيئًا إن كان التسجيل جاريًا بالفعل.
     * @throws SecurityException إن لم يُمنح إذن الميكروفون.
     * @throws IllegalStateException إن تعذرت تهيئة AudioRecord على الجهاز.
     */
    @Synchronized
    fun start(onLevel: ((Float) -> Unit)? = null) {
        if (recording) return
        if (!hasPermission()) throw SecurityException("إذن الميكروفون RECORD_AUDIO غير ممنوح")

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBuffer > 0) { "الجهاز لا يدعم تسجيل 16kHz mono" }

        @Suppress("MissingPermission") // تحققنا من الإذن أعلاه صراحة.
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, SAMPLE_RATE * 2), // ثانية واحدة على الأقل بايتات.
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            "تعذرت تهيئة مسجل الصوت على هذا الجهاز"
        }

        val maxSamples = SAMPLE_RATE * maxDurationMs / 1000
        samples = FloatArray(maxSamples)
        sampleCount = 0
        audioRecord = recorder
        recording = true
        recorder.startRecording()

        recordThread = Thread({
            val chunk = ShortArray(CHUNK_SAMPLES)
            while (recording && sampleCount < maxSamples) {
                val toRead = minOf(chunk.size, maxSamples - sampleCount)
                val read = recorder.read(chunk, 0, toRead)
                if (read < 0) break
                if (read == 0) continue
                var sumSquares = 0.0
                for (i in 0 until read) {
                    val value = chunk[i] / 32768f
                    samples[sampleCount + i] = value
                    sumSquares += (value * value).toDouble()
                }
                sampleCount += read
                onLevel?.invoke(sqrt(sumSquares / read).toFloat().coerceIn(0f, 1f))
            }
        }, "rasd-audio-recorder").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * إيقاف التسجيل وإرجاع العينات الملتقطة (حتى [maxDurationMs]).
     * مصفوفة فارغة إن لم يكن هناك تسجيل جارٍ.
     */
    @Synchronized
    fun stop(): FloatArray {
        if (!recording && audioRecord == null) return FloatArray(0)
        recording = false
        releaseRecorder()
        recordThread?.join(JOIN_TIMEOUT_MS)
        recordThread = null
        return samples.copyOf(sampleCount)
    }

    /** إلغاء التسجيل وإسقاط العينات (PAUSED): لا تحويل لتسجيل جزئي أبدًا. */
    @Synchronized
    fun cancel() {
        recording = false
        releaseRecorder()
        recordThread?.join(JOIN_TIMEOUT_MS)
        recordThread = null
        sampleCount = 0
    }

    private fun releaseRecorder() {
        audioRecord?.let { recorder ->
            try {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop()
                }
            } catch (_: IllegalStateException) {
                // أُوقف بالفعل من النظام؛ التحرير التالي يكفي.
            }
            recorder.release()
        }
        audioRecord = null
    }

    companion object {
        const val SAMPLE_RATE = WhisperEngine.SAMPLE_RATE
        const val DEFAULT_MAX_DURATION_MS = 15_000 // نافذة الاستماع في PLAN.md §4.
        private const val CHUNK_SAMPLES = 1_600 // 100ms عند 16kHz.
        private const val JOIN_TIMEOUT_MS = 1_000L
    }
}
