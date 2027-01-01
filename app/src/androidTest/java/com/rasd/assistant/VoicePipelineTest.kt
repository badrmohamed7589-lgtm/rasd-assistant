package com.rasd.assistant

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rasd.assistant.domain.AppCommand
import com.rasd.assistant.domain.AppCommandParser
import com.rasd.assistant.domain.ClassRef
import com.rasd.assistant.domain.CommandParser
import com.rasd.assistant.domain.ParseResult
import com.rasd.assistant.domain.ParserContext
import com.rasd.assistant.domain.Student
import com.rasd.assistant.voice.SpeechResult
import com.rasd.assistant.voice.WhisperEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * اختبار خط أنابيب الصوت كاملًا على محاكي CI:
 * WAV عربي مولّد في CI (espeak-ng) -> PCM16 16kHz -> whisper بالموديل
 * المشحون في الـAPK -> نص -> محلل الأوامر. لا ميكروفون حقيقي هنا؛
 * التسجيل من مايك جهاز فعلي يبقى اختبار قبول بدر على هاتفه.
 */
@RunWith(AndroidJUnit4::class)
class VoicePipelineTest {

    @Test
    fun arabicWavTranscribesAndParses() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val testContext = instrumentation.context
        val appContext = instrumentation.targetContext

        val wav = testContext.assets.open("voice_command.wav").use { it.readBytes() }
        val pcm = decodePcm16Wav(wav)
        assertTrue("WAV فارغ أو قصير: ${pcm.size}", pcm.size > 16000)

        val candidates = listOf(
            "models/small_egy_acft_q5_0.bin",
            "models/ggml-base-q5_1.bin"
        )
        var lastError: Throwable? = null
        var text: String? = null
        for (path in candidates) {
            try {
                WhisperEngine.fromAsset(appContext, path).use { engine ->
                    when (val result = engine.transcribe(pcm, 16000)) {
                        is SpeechResult.Success -> text = result.text
                        is SpeechResult.Failure ->
                            lastError = IllegalStateException("$path: ${result.reason}")
                        SpeechResult.NeedsManualInput ->
                            lastError = IllegalStateException("$path: طلب إدخالًا يدويًا")
                    }
                }
                if (text != null) break
            } catch (e: Throwable) {
                lastError = e
                Log.e("rasd_voice_test", "فشل $path", e)
            }
        }
        val recognized = text ?: run {
            fail("لم ينتج المحرك نصًا. آخر خطأ: $lastError")
            return
        }
        Log.i("rasd_voice_test", "النص المفهوم من WAV: «$recognized»")
        println("VOICE_TEST_TEXT=$recognized")

        val parsed = CommandParser.parse(
            recognized,
            ParserContext(
                students = listOf(Student(id = "1", name = "أحمد")),
                currentWeek = 5,
                maxScore = 40.0,
                allowedWeeks = listOf(2, 3, 4, 5, 7, 8, 9, 10, 11, 13, 14, 15)
            )
        )
        println("VOICE_TEST_PARSED=$parsed")
        assertTrue(
            "النص «$recognized» لم يُحلَّل كتسجيل درجة: $parsed",
            parsed is ParseResult.Record
        )
    }


    @Test
    fun averageAndDeleteClassWavsTranscribe() {
        val classes = listOf(ClassRef(1, "فصل 1"), ClassRef(2, "فصل 2"))
        // نصوص دقيقة: متوسط يروح لمحلل الدرجات، وحذف فصل نية تأكيد لا تنفيذ
        val avgParsed = CommandParser.parse(
            "طلع متوسط أحمد",
            ParserContext(students = listOf(Student(id = "1", name = "أحمد")), currentWeek = 5)
        )
        println("VOICE_TEST_AVERAGE_PARSED=$avgParsed")
        assertTrue(avgParsed is ParseResult.AverageQuery)
        val delParsed = AppCommandParser.parse("احذف فصل أول", classes)
        println("VOICE_TEST_DELETE_CLASS_PARSED=$delParsed")
        assertTrue(delParsed is AppCommand.DeleteClass)

        for (asset in listOf("voice_average.wav", "voice_delete_class.wav")) {
            val text = transcribeAsset(asset)
            Log.i("rasd_voice_test", "$asset النص المفهوم: «$text»")
            println("VOICE_TEST_TEXT_$asset=$text")
            assertTrue("$asset لم ينتج نصًا", text.isNotBlank())
        }
    }

    private fun transcribeAsset(asset: String): String {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val wav = instrumentation.context.assets.open(asset).use { it.readBytes() }
        val pcm = decodePcm16Wav(wav)
        assertTrue("$asset فارغ: ${pcm.size}", pcm.size > 8000)
        for (path in listOf("models/small_egy_acft_q5_0.bin", "models/ggml-base-q5_1.bin")) {
            try {
                WhisperEngine.fromAsset(instrumentation.targetContext, path).use { engine ->
                    val result = engine.transcribe(pcm, 16000)
                    if (result is SpeechResult.Success) return result.text
                }
            } catch (e: Throwable) {
                Log.e("rasd_voice_test", "فشل $path لـ$asset", e)
            }
        }
        fail("لم ينتج المحرك نصًا لـ$asset")
        return ""
    }

    private fun decodePcm16Wav(bytes: ByteArray): FloatArray {
        // بحث عن مقطع data في WAV قياسي PCM16 أحادي 16kHz (خرج espeak-ng/ffmpeg في CI).
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val id = String(bytes, offset, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(bytes, offset + 4, 4)
                .order(ByteOrder.LITTLE_ENDIAN).int
            if (id == "data") {
                val count = minOf(size, bytes.size - offset - 8) / 2
                val buffer = ByteBuffer.wrap(bytes, offset + 8, count * 2)
                    .order(ByteOrder.LITTLE_ENDIAN)
                return FloatArray(count) { buffer.short / 32768f }
            }
            offset += 8 + size + (size % 2)
        }
        return FloatArray(0)
    }
}
