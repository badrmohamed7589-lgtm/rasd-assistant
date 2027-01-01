package com.rasd.assistant.ocr

import android.content.Context
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.IOException

/**
 * محرك Tesseract للأسماء العربية **المطبوعة**، أوفلاين بالكامل:
 * لا شبكة ولا تنزيل نموذج؛ بيانات اللغة تُشحن داخل الـAPK وتُنسخ مرة
 * واحدة إلى مساحة التطبيق الخاصة.
 *
 * ⚠ هذا الملف لا يُجمَّع قبل إضافة الاعتمادية والأصل (asset) الموثقين
 * بدقة في README.md بجوار هذا الملف (Tesseract4Android عبر JitPack +
 * ‏assets/tessdata/ara.traineddata). لا تدمجه وحده.
 *
 * حدود صريحة:
 * - خط يدوي عربي (أسماء/درجات باليد): غير مدعوم موثوقًا، لا يُستخرج هنا.
 * - صفحة سجل كاملة بجدول ودرجات يدوية: تقسيم Tesseract سيخلط الأعمدة؛
 *   على الواجهة قصّ عمود الأسماء (مع رقم الجلوس إن أمكن) قبل النداء.
 * - الدقة على صورة هاتف لجدول مطبوع صغير غير مقيسة بعد؛ المراجعة
 *   اليدوية إلزامية مهما بدت الثقة عالية.
 *
 * الاستدعاء حاجب ومن خيط خلفي فقط، ومثيل واحد لا يُستدعى بالتزامن
 * (TessBaseAPI نفسه غير آمن خيطيًا؛ نُنشئ مثيلًا لكل صورة ونحرره).
 */
class TesseractOcrEngine(
    context: Context,
    private val assetPath: String = DEFAULT_ASSET_PATH,
    private val language: String = LANGUAGE
) : OcrEngine {

    private val appContext: Context = context.applicationContext

    override val engineId: String = ENGINE_ID

    /** جاهزية مبدئية: وجود أصل بيانات اللغة داخل الـAPK. */
    override val isAvailable: Boolean
        get() = runCatching {
            appContext.assets.open(assetPath).use { it.read() >= 0 }
        }.getOrDefault(false)

    @Synchronized
    override fun recognize(imagePath: String): OcrOutcome {
        val imageFile = File(imagePath)
        if (!imageFile.isFile || imageFile.length() == 0L) {
            return OcrOutcome.Failure(
                OcrFailureReason.IMAGE_UNREADABLE,
                "ملف الصورة غير موجود أو فارغ: $imagePath"
            )
        }
        val dataDir = try {
            ensureTrainedData()
        } catch (e: IOException) {
            return OcrOutcome.Failure(
                OcrFailureReason.MODEL_MISSING,
                "تعذر تجهيز بيانات اللغة العربية ($assetPath): ${e.message}"
            )
        }

        var api: TessBaseAPI? = null
        return try {
            val tess = TessBaseAPI()
            api = tess
            if (!tess.init(dataDir.absolutePath, language)) {
                return OcrOutcome.Failure(
                    OcrFailureReason.MODEL_MISSING,
                    "فشلت تهيئة Tesseract باللغة $language من ${dataDir.absolutePath}"
                )
            }
            // عمود أسماء مقصوص = كتلة نص واحدة منتظمة الأسطر.
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            tess.setImage(imageFile)
            val rawText = tess.getUTF8Text().orEmpty()
            val meanConfidence = tess.meanConfidence().toFloat()
            val lines = readLines(tess).ifEmpty {
                // احتياط: محرك بلا مكرّر أسطر فعّال -> أسطر النص الخام بلا ثقة.
                rawText.lines().filter { it.isNotBlank() }.map { OcrLine(it) }
            }
            OcrOutcome.Success(
                OcrResult(
                    engineId = engineId,
                    lines = lines,
                    rawText = rawText,
                    meanConfidence = meanConfidence
                )
            )
        } catch (e: UnsatisfiedLinkError) {
            OcrOutcome.Failure(
                OcrFailureReason.ENGINE_UNAVAILABLE,
                "مكتبة Tesseract الأصلية غير متاحة على هذا الجهاز: ${e.message}"
            )
        } catch (e: Exception) {
            OcrOutcome.Failure(
                OcrFailureReason.RECOGNITION_FAILED,
                "فشل التعرف على الصورة: ${e.message}"
            )
        } finally {
            runCatching { api?.recycle() }
        }
    }

    /** أسطر بثقة وموضع عبر ResultIterator، بترتيب القراءة؛ المحلل يعيد ترتيبها رأسيًا. */
    private fun readLines(tess: TessBaseAPI): List<OcrLine> {
        val iterator = tess.resultIterator ?: return emptyList()
        val level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
        val lines = mutableListOf<OcrLine>()
        try {
            iterator.begin()
            var guard = 0
            do {
                val text = iterator.getUTF8Text(level)?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    val rect = iterator.getBoundingRect(level)
                    lines += OcrLine(
                        text = text,
                        confidence = iterator.confidence(level),
                        bounds = rect?.let { OcrRect(it.left, it.top, it.right, it.bottom) }
                    )
                }
                guard++
            } while (iterator.next(level) && guard < MAX_LINES)
        } finally {
            runCatching { iterator.delete() }
        }
        return lines
    }

    /**
     * نسخ ara.traineddata من assets إلى filesDir/<DATA_DIR>/tessdata/
     * مرة واحدة، عبر ملف مؤقت ثم إعادة تسمية حتى لا يترك موت العملية
     * نموذجًا مقصوصًا. إصدار المجلد يُرفع عند تغيير بيانات اللغة.
     * @return مجلد البيانات الذي يحتوي tessdata/ (وسيط init الأول).
     */
    private fun ensureTrainedData(): File {
        val dataDir = File(appContext.filesDir, DATA_DIR)
        val tessdataDir = File(dataDir, "tessdata")
        val target = File(tessdataDir, "$language.traineddata")
        if (target.isFile && target.length() > 0L) return dataDir

        if (!tessdataDir.exists() && !tessdataDir.mkdirs()) {
            throw IOException("تعذر إنشاء مجلد tessdata")
        }
        val tmp = File(tessdataDir, "$language.traineddata.tmp")
        appContext.assets.open(assetPath).use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        if (tmp.length() == 0L) {
            tmp.delete()
            throw IOException("أصل بيانات اللغة فارغ: $assetPath")
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        return dataDir
    }

    /** لا حالة محرك دائمة: كل صورة بمثيلها المحرَّر بعدها. */
    override fun close() = Unit

    companion object {
        const val ENGINE_ID: String = "tesseract-ara"
        const val LANGUAGE: String = "ara"

        /** داخل app/src/main/assets/ — يُضاف مع الاعتمادية (README.md). */
        const val DEFAULT_ASSET_PATH: String = "tessdata/ara.traineddata"

        /** ارفع الرقم عند تبديل بيانات اللغة (fast/best) لفرض نسخ جديد. */
        const val DATA_DIR: String = "ocr-tessdata-v1"

        private const val MAX_LINES: Int = 500
    }
}
