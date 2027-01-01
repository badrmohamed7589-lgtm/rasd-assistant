package com.rasd.assistant.voice

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

/** سجل تشخيص صوت داخل التطبيق: آخر الأحداث والأخطاء، بلا أي نص درجات. */
object VoiceDiagnostics {
    private const val TAG = "rasd_voice"
    private const val MAX_LINES = 120

    @Synchronized
    fun log(context: Context, message: String) {
        Log.i(TAG, message)
        runCatching {
            val file = File(context.filesDir, "voice-diagnostics.log")
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            val lines = if (file.exists()) file.readLines() else emptyList()
            file.writeText((lines + "$stamp $message").takeLast(MAX_LINES).joinToString("\n"))
        }
    }

    fun read(context: Context): String = runCatching {
        File(context.filesDir, "voice-diagnostics.log")
            .takeIf { it.exists() }?.readText()?.ifBlank { null }
    }.getOrNull() ?: "لا توجد أحداث صوت مسجلة بعد. جرّب زر الكلام مرة ثم ارجع هنا."

    /** إحصاءات عينات: مدة وذروة ومتوسط مستوى، للتمييز بين صمت حقيقي وفشل تحويل. */
    fun stats(pcm: FloatArray): String {
        if (pcm.isEmpty()) return "عينات=0"
        var peak = 0f
        var sum = 0.0
        for (v in pcm) {
            val a = kotlin.math.abs(v)
            if (a > peak) peak = a
            sum += (v * v).toDouble()
        }
        val rms = sqrt(sum / pcm.size)
        return "عينات=${pcm.size} مدة=${"%.2f".format(Locale.US, pcm.size / 16000.0)}ث " +
            "ذروة=${"%.3f".format(Locale.US, peak)} مستوى=${"%.4f".format(Locale.US, rms)}"
    }

    fun isSilent(pcm: FloatArray): Boolean {
        if (pcm.isEmpty()) return true
        var peak = 0f
        for (v in pcm) peak = maxOf(peak, kotlin.math.abs(v))
        return peak < 0.01f
    }
}
