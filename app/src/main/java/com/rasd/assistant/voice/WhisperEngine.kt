package com.rasd.assistant.voice

import android.content.Context
import android.content.res.AssetFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * محرك whisper.cpp الأوفلاين عبر JNI ‏(app/src/main/cpp/whisper_jni.cpp).
 *
 * تحميل الموديل بترتيب المحاولة:
 * 1. من assets غير مضغوطة (`noCompress += "bin"` في Gradle): يُمرَّر
 *    fd+offset+length إلى الجانب الأصلي الذي يعمل mmap — بلا نسخ.
 * 2. إن فشل فتح الأصل كملف (مضغوط)، يُنسخ مرة واحدة إلى filesDir/models
 *    (كتابة مؤقتة ثم إعادة تسمية) ويُحمَّل من هناك في كل مرة لاحقة مباشرة.
 *
 * بديل موثق غير مفعّل: شحن الموديل كـ`libwhispermodel_egy.so` في jniLibs
 * وتحميله بـ[fromModelFile] من nativeLibraryDir (انظر PLAN.md §3).
 *
 * [transcribe] حاجبة: خيط خلفي فقط، لا خيط الواجهة.
 */
class WhisperEngine private constructor(
    private var handle: Long,
) : SpeechEngine {

    override val engineId: String = "whisper.cpp"
    override val requiresAudio: Boolean = true
    override val isAvailable: Boolean get() = handle != 0L

    @Synchronized
    override fun transcribe(pcm: FloatArray, sampleRate: Int): SpeechResult {
        if (handle == 0L) return SpeechResult.Failure("المحرك مغلق أو لم يُهيأ")
        if (sampleRate != SAMPLE_RATE) {
            return SpeechResult.Failure("معدل العينة $sampleRate غير مدعوم؛ المطلوب $SAMPLE_RATE")
        }
        if (pcm.isEmpty()) return SpeechResult.Failure("لا توجد بيانات صوتية")
        // whisper يحتاج سياقًا كافيًا؛ الأوامر القصيرة جدًا تُبطَّن بصمت
        // حتى ثانيتين على الأقل بدل إرجاع نص فارغ.
        val padded = if (pcm.size < SAMPLE_RATE * 2) {
            FloatArray(SAMPLE_RATE * 2).also { pcm.copyInto(it) }
        } else pcm
        return try {
            val text = nativeTranscribe(handle, padded, LANGUAGE, INITIAL_PROMPT)
            if (text.isBlank()) {
                SpeechResult.Failure("لم يُتعرف على كلام واضح")
            } else {
                SpeechResult.Success(text = text, engineId = engineId)
            }
        } catch (e: IllegalStateException) {
            SpeechResult.Failure(e.message ?: "فشل التحويل في المحرك الأصلي")
        } catch (e: IllegalArgumentException) {
            SpeechResult.Failure(e.message ?: "مدخلات صوتية غير صالحة")
        }
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            nativeRelease(handle)
            handle = 0L
        }
    }

    // واجهة JNI — الأسماء والتوقيعات عقد مع whisper_jni.cpp، لا تُغيَّر من طرف واحد.
    private external fun nativeInitFromFile(modelPath: String, threads: Int): Long
    private external fun nativeInitFromFd(fd: Int, offset: Long, length: Long, threads: Int): Long
    private external fun nativeTranscribe(
        handle: Long,
        pcm: FloatArray,
        language: String,
        initialPrompt: String,
    ): String
    private external fun nativeRelease(handle: Long)

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val LANGUAGE = "ar"

        /**
         * ترجيح مفردات الأرقام بالمصري + أوامر الرصد. هذا ترجيح احتمالي داخل
         * whisper فقط، لا تقييد قاموس صارم؛ التحقق الصارم في مسار domain.
         */
        private const val INITIAL_PROMPT =
            "درجات الطلاب: صفر واحد اتنين تلاتة أربعة خمسة ستة سبعة تمانية تسعة عشرة " +
                "حداشر اتناشر تلتاشر أربعتاشر خمستاشر ستاشر سبعتاشر تمنتاشر تسعتاشر عشرين " +
                "تلاتين أربعين، مرصود، غائب، امسح."

        init {
            System.loadLibrary("whisper_jni")
        }

        private fun defaultThreads(): Int =
            Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

        /**
         * إنشاء من أصل داخل الـAPK، مثل "models/small_egy_acft_q5_0.bin"
         * (egy) أو "models/ggml-base-q5_1.bin" ‏(lite). قد يستغرق تحميل
         * الموديل ثوانيَ على أجهزة ضعيفة: يُستدعى من خيط خلفي.
         *
         * @throws IOException إن غاب الأصل أو تعذرت كتابة النسخة الاحتياطية.
         * @throws IllegalStateException إن فشلت تهيئة المحرك الأصلي.
         */
        fun fromAsset(context: Context, assetPath: String): WhisperEngine {
            val appContext = context.applicationContext
            val threads = defaultThreads()
            val probe = WhisperEngine(0L)
            try {
                appContext.assets.openFd(assetPath).use { afd: AssetFileDescriptor ->
                    // detachFd ينقل ملكية الواصف إلى الجانب الأصلي الذي يغلقه.
                    val fd = afd.parcelFileDescriptor.detachFd()
                    val handle = probe.nativeInitFromFd(fd, afd.startOffset, afd.length, threads)
                    return WhisperEngine(handle)
                }
            } catch (e: FileNotFoundException) {
                // الأصل مضغوط داخل الـAPK (noCompress غير مفعّل) أو غير موجود.
                // إن كان غير موجود أصلًا ستفشل النسخة الاحتياطية بـIOException واضحة.
                val file = copyAssetToFilesDir(appContext, assetPath)
                return WhisperEngine(probe.nativeInitFromFile(file.absolutePath, threads))
            }
        }

        /** إنشاء من ملف عادي (filesDir، أو nativeLibraryDir عند شحن lib*.so). */
        fun fromModelFile(modelFile: File): WhisperEngine {
            require(modelFile.isFile) { "ملف الموديل غير موجود: ${modelFile.absolutePath}" }
            val probe = WhisperEngine(0L)
            val handle = probe.nativeInitFromFile(modelFile.absolutePath, defaultThreads())
            return WhisperEngine(handle)
        }

        private fun copyAssetToFilesDir(context: Context, assetPath: String): File {
            val dir = File(context.filesDir, "models").apply { mkdirs() }
            val target = File(dir, File(assetPath).name)
            if (target.isFile && target.length() > 0L) return target
            val tmp = File(dir, target.name + ".part")
            context.assets.open(assetPath).use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            check(tmp.renameTo(target)) { "تعذرت إعادة تسمية نسخة الموديل إلى ${target.name}" }
            return target
        }
    }
}
