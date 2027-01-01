package com.rasd.assistant.ocr

/** أسباب فشل OCR القابلة للعرض والتمييز في الواجهة. */
enum class OcrFailureReason {
    /** المكتبة الأصلية غير متاحة/فشل تحميلها على هذا الجهاز. */
    ENGINE_UNAVAILABLE,

    /** ملف الصورة غير موجود أو غير قابل للقراءة/الفك. */
    IMAGE_UNREADABLE,

    /** بيانات اللغة (ara.traineddata) غير موجودة أو فشلت تهيئتها. */
    MODEL_MISSING,

    /** فشل التعرف نفسه لسبب آخر. */
    RECOGNITION_FAILED
}

/**
 * نتيجة محاولة تعرف واحدة.
 *
 * ملحوظة عقد مهمة: [Success] اقتراحات خام، وليست أسماء صالحة للحفظ.
 * تمر حتمًا على [NameLineParser] ثم مراجعة يدوية في [NameReviewSession]،
 * ولا تُكتب في قاعدة البيانات إلا بتأكيد صريح من بدر.
 */
sealed interface OcrOutcome {
    data class Success(val result: OcrResult) : OcrOutcome
    data class Failure(val reason: OcrFailureReason, val message: String) : OcrOutcome

    /** المحرك لا يقرأ صورًا (مسار يدوي): على الواجهة عرض قائمة أسماء فارغة قابلة للتحرير. */
    data object NeedsManualEntry : OcrOutcome
}

/**
 * واجهة محرك OCR القابلة للاستبدال، على نمط SpeechEngine في voice/.
 *
 * التنفيذان: [TesseractOcrEngine] (أسماء مطبوعة عربية أوفلاين، يحتاج
 * الاعتمادية الموثقة في README.md) و[ManualOcrEngine] (إدخال يدوي مكافئ
 * في النتيجة: نفس المراجعة ونفس الحفظ بعد التأكيد).
 *
 * حدود صريحة: هذا المسار للأسماء **المطبوعة** فقط. الخط اليدوي العربي
 * (أسماء أو درجات مكتوبة باليد) خارج قدرة Tesseract الموثوقة، ولا يُستخرج
 * هنا ولا يُخمَّن؛ يُدخل يدويًا في المراجعة.
 *
 * [recognize] دالة حاجبة قد تستغرق ثوانيَ على صورة صفحة كاملة: تُستدعى
 * من خيط خلفي فقط، والمثيل الواحد ليس آمنًا للاستدعاء المتزامن.
 */
interface OcrEngine : AutoCloseable {
    val engineId: String

    /** هل المحرك جاهز مبدئيًا؟ الفشل الفعلي يظهر في [OcrOutcome.Failure] أيضًا. */
    val isAvailable: Boolean

    /**
     * @param imagePath مسار ملف صورة محلي (يُفضَّل قصّ عمود الأسماء قبل النداء؛
     *   انظر عقد الواجهة في README.md). لا تُقبل روابط شبكة: أوفلاين 100%.
     */
    fun recognize(imagePath: String): OcrOutcome

    override fun close()
}

/**
 * مسار الإدخال اليدوي المكافئ: لا مكتبة ولا نموذج، والواجهة تعرض قائمة
 * أسماء فارغة بترتيب الصورة تُملأ يدويًا وتدخل نفس المراجعة والحفظ.
 * يفيد عند فشل المحرك، أو سجل مكتوب بخط اليد، أو صورة رديئة.
 */
class ManualOcrEngine : OcrEngine {
    override val engineId: String = "manual"
    override val isAvailable: Boolean = true

    override fun recognize(imagePath: String): OcrOutcome = OcrOutcome.NeedsManualEntry

    override fun close() = Unit
}
