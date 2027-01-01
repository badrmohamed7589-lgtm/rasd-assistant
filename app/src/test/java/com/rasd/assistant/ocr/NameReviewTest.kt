package com.rasd.assistant.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NameReviewTest {

    private val image = OcrImageRef(localPath = "/cache/ocr/page.jpg", widthPx = 1200, heightPx = 1600)

    private fun ocrSession(): NameReviewSession = NameReviewSession.fromOcr(
        image,
        OcrResult(
            engineId = "tesseract-ara",
            lines = listOf(
                OcrLine("اسم الطالب", confidence = 95f),
                OcrLine("1 أحمد محمد", confidence = 88f),
                OcrLine("2 فاطمه علي", confidence = 51f)
            ),
            rawText = "اسم الطالب\n1 أحمد محمد\n2 فاطمه علي"
        )
    )

    @Test
    fun `جلسة OCR اقتراحات للمراجعة لا حفظ تلقائي`() {
        val session = ocrSession()
        assertEquals(listOf("أحمد محمد", "فاطمه علي"), session.entries.map { it.text })
        assertEquals(1, session.rejected.size)
        assertEquals(RejectReason.HEADER, session.rejected.single().reason)
        assertTrue(NameWarning.LOW_CONFIDENCE in session.entries[1].warnings)
        assertTrue(session.canConfirm)
        // الأسماء لا تخرج للحفظ إلا بنداء التأكيد الصريح.
        assertEquals(
            listOf("أحمد محمد", "فاطمه علي"),
            session.namesForSaveAfterUserConfirmation()
        )
    }

    @Test
    fun `تعديل وحذف وإضافة ونقل بترتيب الصورة`() {
        var session = ocrSession()
        val fatmaId = session.entries[1].id

        session = session.edit(fatmaId, "فاطمة علي حسن")
        assertEquals("فاطمة علي حسن", session.entries[1].text)
        assertTrue(session.entries[1].edited)

        // اسم فات القراءة (خط يدوي مثلًا) يُضاف يدويًا في موضعه.
        session = session.add("مريم خالد", afterEntryId = session.entries[0].id)
        assertEquals(
            listOf("أحمد محمد", "مريم خالد", "فاطمة علي حسن"),
            session.entries.map { it.text }
        )
        assertEquals(ReviewOrigin.MANUAL, session.entries[1].origin)

        session = session.move(session.entries[2].id, toIndex = 0)
        assertEquals(
            listOf("فاطمة علي حسن", "أحمد محمد", "مريم خالد"),
            session.entries.map { it.text }
        )

        session = session.remove(session.entries[1].id)
        assertEquals(listOf("فاطمة علي حسن", "مريم خالد"), session.entries.map { it.text })
        assertEquals(
            listOf("فاطمة علي حسن", "مريم خالد"),
            session.namesForSaveAfterUserConfirmation()
        )
    }

    @Test
    fun `سطر فارغ أو قائمة فارغة يمنع التأكيد`() {
        val blanked = ocrSession().edit(ocrSession().entries[0].id, "   ")
        assertFalse(blanked.canConfirm)
        assertTrue(blanked.validate().any { it is ReviewIssue.BlankEntry })
        assertThrows(IllegalStateException::class.java) {
            blanked.namesForSaveAfterUserConfirmation()
        }

        val empty = NameReviewSession.manual(image)
        assertFalse(empty.canConfirm)
        assertEquals(listOf(ReviewIssue.Empty), empty.validate())
    }

    @Test
    fun `التكرار تنبيه لا منع`() {
        val session = NameReviewSession.fromText(image, "أحمد محمد\nأحمد محمد")
        assertTrue(session.canConfirm)
        val duplicates = session.validate().filterIsInstance<ReviewIssue.DuplicateName>()
        assertEquals(1, duplicates.size)
        assertEquals(2, duplicates.single().entryIds.size)
    }

    @Test
    fun `جلسة يدوية فارغة تُملأ بترتيب الصورة`() {
        val session = NameReviewSession.manual(image)
            .add("أحمد محمد")
            .add("فاطمة علي")
        assertEquals("manual", session.engineId)
        assertEquals(
            listOf("أحمد محمد", "فاطمة علي"),
            session.namesForSaveAfterUserConfirmation()
        )
    }

    @Test
    fun `محرك يدوي يطلب إدخالًا ولا يدّعي قراءة`() {
        val engine = ManualOcrEngine()
        assertTrue(engine.isAvailable)
        assertEquals(OcrOutcome.NeedsManualEntry, engine.recognize("/cache/ocr/page.jpg"))
        engine.close()
    }
}
