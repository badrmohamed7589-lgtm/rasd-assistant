package com.rasd.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationMachineTest {

    private fun listening(index: Int = 0, total: Int = 3) =
        DictationState(DictationStateKind.LISTENING, index, total)

    @Test
    fun `البدء والنطق ثم الاستماع`() {
        val started = DictationMachine.transition(
            DictationState(), DictationEvent.Start(3)
        )
        assertTrue(started.accepted)
        assertEquals(DictationStateKind.SPEAKING, started.state.kind)
        assertEquals(0, started.state.index)
        assertEquals(DictationEffect.SPEAK_CURRENT, started.effect)

        val heard = DictationMachine.transition(started.state, DictationEvent.SpeechFinished)
        assertEquals(DictationStateKind.LISTENING, heard.state.kind)
        assertEquals(DictationEffect.NONE, heard.effect)

        val empty = DictationMachine.transition(DictationState(), DictationEvent.Start(0))
        assertEquals(DictationStateKind.DONE, empty.state.kind)
    }

    @Test
    fun `التنقل والحدود`() {
        val next = DictationMachine.transition(listening(0), DictationEvent.Next)
        assertEquals(DictationStateKind.SPEAKING, next.state.kind)
        assertEquals(1, next.state.index)

        // آخر طالب + اللي بعده = انتهاء
        val done = DictationMachine.transition(listening(2), DictationEvent.Next)
        assertEquals(DictationStateKind.DONE, done.state.kind)
        assertEquals(DictationEffect.FINISHED, done.effect)

        // أول طالب + ارجع = بقاء وإعادة نطق، لا خروج عن الحد
        val first = DictationMachine.transition(listening(0), DictationEvent.Previous)
        assertTrue(first.accepted)
        assertEquals(0, first.state.index)
        assertEquals(DictationEffect.SPEAK_CURRENT, first.effect)

        val back = DictationMachine.transition(listening(2), DictationEvent.Previous)
        assertEquals(1, back.state.index)

        val repeat = DictationMachine.transition(listening(1), DictationEvent.Repeat)
        assertEquals(1, repeat.state.index)
        assertEquals(DictationStateKind.SPEAKING, repeat.state.kind)
    }

    @Test
    fun `إيقاف واستئناف وإنهاء ومن الأول`() {
        val paused = DictationMachine.transition(listening(1), DictationEvent.Pause)
        assertEquals(DictationStateKind.PAUSED, paused.state.kind)
        assertEquals(DictationEffect.STOP_SPEAKING, paused.effect)

        // أثناء الإيقاف لا تنقل
        assertFalse(DictationMachine.transition(paused.state, DictationEvent.Next).accepted)
        assertFalse(DictationMachine.transition(paused.state, DictationEvent.Previous).accepted)

        val resumed = DictationMachine.transition(paused.state, DictationEvent.Resume)
        assertEquals(DictationStateKind.SPEAKING, resumed.state.kind)
        assertEquals(1, resumed.state.index) // يعيد نطق نفس الطالب

        val finished = DictationMachine.transition(listening(1), DictationEvent.Finish)
        assertEquals(DictationStateKind.DONE, finished.state.kind)

        val restarted = DictationMachine.transition(listening(2), DictationEvent.Restart)
        assertEquals(0, restarted.state.index)
        assertEquals(DictationStateKind.SPEAKING, restarted.state.kind)

        val restartedAfterDone = DictationMachine.transition(finished.state, DictationEvent.Restart)
        assertEquals(0, restartedAfterDone.state.index)
    }

    @Test
    fun `الصمت لا ينقل الحالة أبدًا`() {
        for (state in listOf(
            listening(1),
            DictationState(DictationStateKind.SPEAKING, 1, 3),
            DictationState(DictationStateKind.PAUSED, 1, 3)
        )) {
            val result = DictationMachine.transition(state, DictationEvent.Silence)
            assertEquals(state, result.state)
            assertEquals(DictationEffect.NONE, result.effect)
        }
    }

    @Test
    fun `أوامر الرصد والمسح والتعديل مرفوضة أثناء الإملاء بصفر كتابات`() {
        for (text in listOf(
            "سجل أحمد الأسبوع 5 درجة 18",
            "امسح درجة أحمد الأسبوع 5",
            "عدل درجة أحمد الأسبوع 5 لـ16",
            "احذف درجة أحمد",
            "شيل الغياب"
        )) {
            val event = DictationMachine.parseCommand(text)
            assertTrue("$text ← $event", event is DictationEvent.Forbidden)
            val state = listening(1)
            val result = DictationMachine.transition(state, event!!)
            assertFalse(text, result.accepted)
            assertEquals(text, state, result.state)
            assertEquals(text, DictationEffect.NONE, result.effect)
        }
    }

    @Test
    fun `تحويل أوامر الإملاء المنطوقة`() {
        val cases = listOf(
            "اللي بعده" to DictationEvent.Next,
            "التالي" to DictationEvent.Next,
            "كرر" to DictationEvent.Repeat,
            "عيد" to DictationEvent.Repeat,
            "ارجع" to DictationEvent.Previous,
            "اللي قبله" to DictationEvent.Previous,
            "قف" to DictationEvent.Pause,
            "وقف" to DictationEvent.Pause,
            "كمل" to DictationEvent.Resume,
            "إنهاء" to DictationEvent.Finish,
            "خلصنا" to DictationEvent.Finish,
            "من الأول" to DictationEvent.Restart
        )
        for ((text, expected) in cases) {
            assertEquals(text, expected, DictationMachine.parseCommand(text))
        }
        assertNull(DictationMachine.parseCommand("كلام غير مفهوم"))
        assertNull(DictationMachine.parseCommand(""))
    }

    @Test
    fun `حالات غير صالحة تُرفض بلا تغيير`() {
        val idle = DictationState()
        for (event in listOf(
            DictationEvent.Next, DictationEvent.Pause, DictationEvent.Resume,
            DictationEvent.Finish, DictationEvent.Restart, DictationEvent.Repeat
        )) {
            val result = DictationMachine.transition(idle, event)
            assertFalse("$event", result.accepted)
            assertEquals(idle, result.state)
        }
        // بدء جديد أثناء إملاء جارٍ مرفوض
        assertFalse(
            DictationMachine.transition(listening(0), DictationEvent.Start(5)).accepted
        )
        // استئناف بلا إيقاف مرفوض
        assertFalse(
            DictationMachine.transition(listening(0), DictationEvent.Resume).accepted
        )
    }
}
