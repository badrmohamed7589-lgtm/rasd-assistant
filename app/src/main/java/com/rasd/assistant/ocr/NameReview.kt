package com.rasd.assistant.ocr

import com.rasd.assistant.domain.ArabicText

/** مصدر سطر في قائمة المراجعة. */
enum class ReviewOrigin { OCR, MANUAL }

/**
 * سطر واحد في مراجعة الأسماء قبل الحفظ.
 * [text] قابل للتحرير دائمًا؛ [confidence]/[warnings] من القراءة الأصلية
 * وتفقد معناها بعد تحرير بدر للسطر ([edited] = true).
 */
data class ReviewEntry(
    val id: Long,
    val text: String,
    val origin: ReviewOrigin,
    val confidence: Float? = null,
    val seatNumberHint: Int? = null,
    val warnings: Set<NameWarning> = emptySet(),
    val edited: Boolean = false
)

/** مشكلة تمنع أو تنبّه قبل تأكيد الحفظ. */
sealed interface ReviewIssue {
    /** لا أسماء أصلًا: لا شيء يُحفظ. */
    data object Empty : ReviewIssue

    /** سطر فارغ بعد التحرير: يُحذف أو يُملأ قبل الحفظ. */
    data class BlankEntry(val entryId: Long) : ReviewIssue

    /**
     * اسمان متطابقان بعد التطبيع. تنبيه لا منع: طالبان بنفس الاسم حالة
     * مشروعة يميزها رقم الجلوس، لكن التكرار قد يكون قراءة مزدوجة لسطر واحد.
     */
    data class DuplicateName(val text: String, val entryIds: List<Long>) : ReviewIssue
}

/**
 * جلسة مراجعة أسماء مستخرجة من صورة سجل (أو إدخال يدوي)، بترتيب الصورة.
 *
 * نموذج غير قابل للتعديل في مكانه: كل عملية تُرجع جلسة جديدة، فتناسب
 * StateFlow في الواجهة. لا تعرف الجلسة قاعدة البيانات ولا تحفظ شيئًا؛
 * الحفظ خطوة واجهة صريحة بعد تأكيد بدر:
 *
 * ```
 * val names = session.namesForSaveAfterUserConfirmation()
 * repository.addStudentsBulk(classId, names) // رقم جلوس تسلسلي بترتيب القائمة
 * ```
 *
 * لا حفظ تلقائي أبدًا: لا عند نجاح OCR، ولا عند إغلاق الشاشة، ولا عند
 * انقضاء وقت. الإلغاء يرمي الجلسة والصورة المؤقتة معًا.
 */
data class NameReviewSession(
    val image: OcrImageRef?,
    val entries: List<ReviewEntry>,
    /** أسطر رفضها المحلل (عناوين/أرقام) لعرض عددها وسببها عند الطلب. */
    val rejected: List<RejectedLine> = emptyList(),
    /** محرك القراءة، أو "manual" للإدخال اليدوي. */
    val engineId: String = "manual",
    private val nextId: Long = (entries.maxOfOrNull { it.id } ?: 0L) + 1L
) {
    val size: Int get() = entries.size

    /** تعديل نص سطر. النص الفارغ مسموح مؤقتًا ويظهر في [validate]. */
    fun edit(entryId: Long, newText: String): NameReviewSession = copy(
        entries = entries.map {
            if (it.id == entryId) it.copy(text = newText, edited = true) else it
        }
    )

    /** حذف سطر (اسم زائد/مكرر قراءة). الحذف هنا لا يمس قاعدة البيانات. */
    fun remove(entryId: Long): NameReviewSession =
        copy(entries = entries.filterNot { it.id == entryId })

    /**
     * إضافة اسم يدوي (سطر فات القراءة أو خط يدوي) بعد [afterEntryId]،
     * أو في آخر القائمة إن كان null أو غير موجود.
     */
    fun add(text: String, afterEntryId: Long? = null): NameReviewSession {
        val entry = ReviewEntry(id = nextId, text = text, origin = ReviewOrigin.MANUAL)
        val index = entries.indexOfFirst { it.id == afterEntryId }
        val newEntries = if (index < 0) {
            entries + entry
        } else {
            entries.toMutableList().apply { add(index + 1, entry) }
        }
        return copy(entries = newEntries, nextId = nextId + 1L)
    }

    /** نقل سطر إلى موضع جديد (تصحيح ترتيب قراءة) مع قصّ الموضع لحدود القائمة. */
    fun move(entryId: Long, toIndex: Int): NameReviewSession {
        val from = entries.indexOfFirst { it.id == entryId }
        if (from < 0) return this
        val mutable = entries.toMutableList()
        val entry = mutable.removeAt(from)
        mutable.add(toIndex.coerceIn(0, mutable.size), entry)
        return copy(entries = mutable)
    }

    /** فحص ما قبل التأكيد: فارغ/أسطر فارغة مانعة، والتكرار تنبيه فقط. */
    fun validate(): List<ReviewIssue> {
        if (entries.isEmpty()) return listOf(ReviewIssue.Empty)
        val issues = mutableListOf<ReviewIssue>()
        entries.filter { it.text.isBlank() }
            .forEach { issues += ReviewIssue.BlankEntry(it.id) }
        entries.filter { it.text.isNotBlank() }
            .groupBy { ArabicText.normalize(it.text) }
            .filterValues { it.size > 1 }
            .forEach { (_, group) ->
                issues += ReviewIssue.DuplicateName(
                    text = group.first().text.trim(),
                    entryIds = group.map { it.id }
                )
            }
        return issues
    }

    /** هل يمكن تفعيل زر «حفظ الأسماء»؟ (التكرار وحده لا يمنع). */
    val canConfirm: Boolean
        get() = entries.isNotEmpty() && entries.none { it.text.isBlank() }

    /**
     * الأسماء النهائية بترتيبها للمراجعة، مقصوصة الأطراف.
     * تُستدعى فقط بعد ضغط بدر زر التأكيد صراحة؛ أي استدعاء آخر خطأ واجهة.
     */
    fun namesForSaveAfterUserConfirmation(): List<String> {
        check(canConfirm) { "لا حفظ قبل مراجعة مكتملة: قائمة فارغة أو سطر فارغ" }
        return entries.map { it.text.trim() }
    }

    companion object {
        /** جلسة من نتيجة OCR: تحليل الأسطر ثم مراجعة، بلا أي حفظ. */
        fun fromOcr(image: OcrImageRef?, result: OcrResult): NameReviewSession {
            val parsed = NameLineParser.parse(result)
            return fromParsed(image, parsed, result.engineId)
        }

        /** جلسة من نص ملصوق متعدد الأسطر (بديل سريع عند تعذر القراءة). */
        fun fromText(image: OcrImageRef?, rawText: String): NameReviewSession =
            fromParsed(image, NameLineParser.parseText(rawText), engineId = "manual")

        /** جلسة يدوية فارغة بترتيب الصورة: تُملأ اسمًا اسمًا. */
        fun manual(image: OcrImageRef?): NameReviewSession =
            NameReviewSession(image = image, entries = emptyList(), engineId = "manual")

        private fun fromParsed(
            image: OcrImageRef?,
            parsed: NameParseResult,
            engineId: String
        ): NameReviewSession {
            val entries = parsed.suggestions.mapIndexed { index, s ->
                ReviewEntry(
                    id = index + 1L,
                    text = s.text,
                    origin = ReviewOrigin.OCR,
                    confidence = s.confidence,
                    seatNumberHint = s.seatNumberHint,
                    warnings = s.warnings
                )
            }
            return NameReviewSession(
                image = image,
                entries = entries,
                rejected = parsed.rejected,
                engineId = engineId,
                nextId = entries.size + 1L
            )
        }
    }
}
