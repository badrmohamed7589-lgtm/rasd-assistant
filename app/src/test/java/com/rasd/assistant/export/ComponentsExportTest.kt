package com.rasd.assistant.export

import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.WeekGrade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** تصدير ونسخ احتياطي للخانات الثلاث والمجموع القديم بلا خانات. */
class ComponentsExportTest {

    @Test
    fun `خلايا الأسبوع الأربع لكل حالة`() {
        assertEquals(
            listOf("15", "10", "10", "35"),
            ExportFormat.weekCells(
                WeekGrade(
                    components = ComponentScores(
                        assessment = 15.0, homework = 10.0, attendance = 10.0
                    )
                )
            )
        )
        // مرصود جزئيًا: حاضر وشرطات ومجموع الحاضر
        assertEquals(
            listOf("15", "—", "9.5", "24.5"),
            ExportFormat.weekCells(
                WeekGrade(
                    components = ComponentScores(assessment = 15.0, attendance = 9.5)
                )
            )
        )
        // مجموع قديم: شرطات في الخانات وقيمته في المجموع
        assertEquals(
            listOf("—", "—", "—", "33"),
            ExportFormat.weekCells(WeekGrade(legacyTotal = 33.0))
        )
        assertEquals(
            listOf("غ", "غ", "غ", "غ"),
            ExportFormat.weekCells(WeekGrade.ABSENT)
        )
        assertEquals(
            listOf("—", "—", "—", "—"),
            ExportFormat.weekCells(WeekGrade.UNRECORDED)
        )
        assertEquals(
            listOf("—", "—", "—", "—"),
            ExportFormat.weekCells(
                WeekGrade(
                    components = ComponentScores(assessment = 15.0),
                    isDeleted = true
                )
            )
        )
    }

    @Test
    fun `طالب بخانات يغلب مجموع الواجهة القديمة في التصدير والمتوسط`() {
        val student = StudentExportData(
            id = "s1", name = "أحمد",
            grades = mapOf(2 to GradeState.Recorded(20.0)),
            weekGrades = mapOf(
                2 to WeekGrade(
                    components = ComponentScores(
                        assessment = 15.0, homework = 10.0, attendance = 10.0
                    )
                )
            )
        )
        assertEquals(35.0, student.weekGradeOf(2).effectiveValue, 1e-9)
        assertEquals(GradeState.Recorded(35.0), student.gradeOf(2))
        assertEquals(35.0, student.averageOver(listOf(2, 3)).sum, 1e-9)
        assertFalse(student.hasLegacyTotalIn(listOf(2, 3)))

        val legacyStudent = StudentExportData(
            id = "s2", name = "سارة",
            grades = mapOf(2 to GradeState.Recorded(20.0))
        )
        assertTrue(legacyStudent.weekGradeOf(2).isLegacyTotalOnly)
        assertTrue(legacyStudent.hasLegacyTotalIn(listOf(2, 3)))
    }

    private fun backupWith(grade: BackupGrade, schema: Int = 2): BackupData = BackupData(
        schemaVersion = schema,
        exportedAtMillis = 1000L,
        classes = listOf(
            BackupClass(
                id = "c1", name = "3-1", maxScore = 40.0,
                students = listOf(
                    BackupStudent(id = "s1", name = "أحمد", seatNumber = 1, grades = listOf(grade))
                )
            )
        )
    )

    @Test
    fun `نسخة بالخانات صالحة ونسخة قديمة بمجموع فقط صالحة`() {
        val components = ComponentScores(
            assessment = 15.0, homework = 10.0, attendance = 10.0
        )
        val new = backupWith(
            BackupGrade(
                week = 5, state = GradeState.Recorded(35.0),
                updatedAtMillis = 100L, components = components
            )
        )
        BackupCore.validate(new) // لا يرمي
        val restored = new.classes.single().students.single().grades.single()
        assertEquals(components, restored.toWeekGrade().components)
        assertFalse(restored.toWeekGrade().isLegacyTotalOnly)

        // مخطط 1: مجموع بلا خانات يبقى مجموعًا قديمًا عند الاستعادة
        val old = backupWith(
            BackupGrade(week = 5, state = GradeState.Recorded(33.0), updatedAtMillis = 100L),
            schema = 1
        )
        BackupCore.validate(old) // لا يرمي
        val oldGrade = old.classes.single().students.single().grades.single()
        assertNull(oldGrade.components)
        assertTrue(oldGrade.toWeekGrade().isLegacyTotalOnly)
        assertEquals(33.0, oldGrade.toWeekGrade().effectiveValue, 1e-9)
    }

    @Test
    fun `نسخة بخانات لا تطابق مجموعها أو غياب بخانات مرفوضة`() {
        val mismatched = backupWith(
            BackupGrade(
                week = 5, state = GradeState.Recorded(30.0),
                components = ComponentScores(
                    assessment = 15.0, homework = 10.0, attendance = 10.0
                )
            )
        )
        val absentWithComponents = backupWith(
            BackupGrade(
                week = 5, state = GradeState.Absent,
                components = ComponentScores(homework = 10.0)
            )
        )
        val legacyWithComponents = backupWith(
            BackupGrade(
                week = 5, state = GradeState.Recorded(10.0),
                components = ComponentScores(homework = 10.0),
                legacyTotalOnly = true
            )
        )
        for (data in listOf(mismatched, absentWithComponents, legacyWithComponents)) {
            try {
                BackupCore.validate(data)
                fail("كان يجب رفض نسخة غير متسقة")
            } catch (expected: BackupException) {
                // متوقع
            }
        }
    }

    @Test
    fun `دمج النسخ الأحدث يفوز بخاناته والممسوح بخاناته محفوظ`() {
        val current = backupWith(
            BackupGrade(week = 5, state = GradeState.Recorded(33.0), updatedAtMillis = 100L)
        )
        val incoming = backupWith(
            BackupGrade(
                week = 5, state = GradeState.Recorded(35.0), updatedAtMillis = 200L,
                components = ComponentScores(
                    assessment = 15.0, homework = 10.0, attendance = 10.0
                )
            )
        )
        val merged = BackupCore.merge(current, incoming)
        assertEquals(2, merged.schemaVersion)
        val grade = merged.classes.single().students.single().grades.single()
        assertEquals(15.0, grade.components!!.assessment!!, 1e-9)
        assertEquals(35.0, grade.toWeekGrade().effectiveValue, 1e-9)

        // ممسوح في السلة بخاناته: صالح ويُستعاد ممسوحًا بخاناته
        val trashed = backupWith(
            BackupGrade(
                week = 5, state = GradeState.Deleted, updatedAtMillis = 100L,
                components = ComponentScores(assessment = 15.0, homework = 10.0)
            )
        )
        BackupCore.validate(trashed)
        val trashedGrade = trashed.classes.single().students.single().grades.single()
        assertTrue(trashedGrade.toWeekGrade().isDeleted)
        assertEquals(15.0, trashedGrade.toWeekGrade().components.assessment!!, 1e-9)
    }
}
