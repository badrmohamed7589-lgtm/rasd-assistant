package com.rasd.assistant.ocr

/**
 * نماذج OCR نقية (بلا android.*) حتى تُختبر النواة على JVM وحتى لا ترتبط
 * الواجهة بمحرك بعينه. القرار والأرقام والاعتماديات في README.md بجوار هذا الملف.
 *
 * عقد صارم: مخرجات OCR «اقتراحات» فقط. لا يُحفظ أي اسم تلقائيًا أبدًا؛
 * الحفظ يحدث فقط بعد مراجعة بدر الصريحة عبر [NameReviewSession].
 */

/** مستطيل سطر في إحداثيات الصورة المُدخلة (بكسل، الأصل أعلى اليسار). */
data class OcrRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * سطر واحد كما قرأه المحرك، قبل أي تنظيف.
 * @param confidence ثقة المحرك 0..100 إن وفّرها، وإلا null. الثقة مؤشر
 *   مراجعة فقط، لا تُستخدم لحذف اسم صامتًا.
 */
data class OcrLine(
    val text: String,
    val confidence: Float? = null,
    val bounds: OcrRect? = null
)

/** نتيجة تعرف كاملة من محرك واحد على صورة واحدة. */
data class OcrResult(
    val engineId: String,
    val lines: List<OcrLine>,
    /** النص الخام كما خرج من المحرك، للتشخيص وعرض «النص الخام» عند الحاجة. */
    val rawText: String,
    val meanConfidence: Float? = null
)

/**
 * مرجع صورة السجل داخل مساحة التطبيق الخاصة (cache/files).
 * الصورة لا تغادر الجهاز (لا INTERNET أصلًا)، وعلى الواجهة حذف الملف
 * بعد الحفظ أو الإلغاء حتى لا تتراكم صور كشوف الطلاب.
 */
data class OcrImageRef(
    val localPath: String,
    val widthPx: Int? = null,
    val heightPx: Int? = null
)
