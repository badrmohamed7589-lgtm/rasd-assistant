package com.rasd.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCommandsTest {
    private val classes = listOf(
        ClassRef(1, "فصل 1"), ClassRef(2, "فصل 2"), ClassRef(3, "فصل 3")
    )

    @Test fun deleteFirstClassIsIntentOnly() {
        val r = AppCommandParser.parse("احذف فصل أول", classes)
        assertTrue(r is AppCommand.DeleteClass)
        assertEquals(1L, (r as AppCommand.DeleteClass).classRef.id)
    }

    @Test fun openSecondClass() {
        val r = AppCommandParser.parse("افتح فصل تاني", classes)
        assertTrue(r is AppCommand.OpenClass)
        assertEquals(2L, (r as AppCommand.OpenClass).classRef.id)
    }

    @Test fun addClassAndStudent() {
        assertEquals(
            AppCommand.AddClass("أولى ثالث"),
            AppCommandParser.parse("ضيف فصل أولى ثالث", classes)
        )
        assertEquals(
            AppCommand.AddStudent("محمد علي"),
            AppCommandParser.parse("ضيف طالب محمد علي", classes)
        )
    }

    @Test fun navigationDictationExportSearch() {
        assertEquals(
            AppCommand.Open(AppDestination.TRASH),
            AppCommandParser.parse("افتح السلة", classes)
        )
        assertEquals(
            AppCommand.StartDictation,
            AppCommandParser.parse("ابدأ الإملاء", classes)
        )
        assertEquals(
            AppCommand.Export(ExportKind.XLSX),
            AppCommandParser.parse("صدر إكسل", classes)
        )
        assertEquals(
            AppCommand.SearchStudent("أحمد"),
            AppCommandParser.parse("دور على أحمد", classes)
        )
    }

    @Test fun settingsCommands() {
        assertEquals(
            AppCommand.SetCurrentWeek(5),
            AppCommandParser.parse("خلي الأسبوع الحالي خمسة", classes)
        )
        assertEquals(
            AppCommand.AddWeek(6),
            AppCommandParser.parse("ضيف أسبوع ستة", classes)
        )
        assertEquals(
            AppCommand.RemoveWeek(6),
            AppCommandParser.parse("احذف أسبوع ستة", classes)
        )
        assertEquals(
            AppCommand.SetDivisor(10),
            AppCommandParser.parse("خلي المقسوم عليه عشرة", classes)
        )
        assertEquals(
            AppCommand.SetDivisor(null),
            AppCommandParser.parse("خلي المقسوم تلقائي", classes)
        )
        assertEquals(
            AppCommand.SetRounding(AverageRounding.HALF),
            AppCommandParser.parse("خلي التقريب لأقرب نص", classes)
        )
    }

    @Test fun gradeCommandsNotStolen() {
        // متوسط/تسجيل درجات يفضلوا لمحلل الدرجات
        assertEquals(null, AppCommandParser.parse("طلع متوسط أحمد", classes))
        assertEquals(null, AppCommandParser.parse("سجل أحمد الأسبوع خمسة تمنتاشر", classes))
        assertEquals(null, AppCommandParser.parse("امسح درجة أحمد الأسبوع خمسة", classes))
    }
}
