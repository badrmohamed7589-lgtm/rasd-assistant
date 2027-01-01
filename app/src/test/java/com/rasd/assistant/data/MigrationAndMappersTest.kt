package com.rasd.assistant.data

import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.WeekGrade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبار منطقي لهجرة 1←2 وتحويلات الخانات بلا Room فعلي
 * (لا Java محليًا؛ تنفيذ الهجرة على قاعدة حقيقية في CI/الجهاز).
 */
class MigrationAndMappersTest {

    @Test
    fun `هجرة الخانات تضيف الأعمدة وتعلم المجموع القديم بلا حذف أو تغيير قيمة`() {
        val sql = RasdMigrations.MIGRATION_1_2_SQL
        // أعمدة خانات nullable في الدرجات وسجل التعديلات
        for (column in listOf(
            "assessmentScore", "homeworkScore", "attendanceScore"
        )) {
            assertTrue(
                column,
                sql.any { it == "ALTER TABLE grades ADD COLUMN $column REAL" }
            )
        }
        for (column in listOf(
            "oldAssessmentScore", "oldHomeworkScore", "oldAttendanceScore",
            "newAssessmentScore", "newHomeworkScore", "newAttendanceScore"
        )) {
            assertTrue(
                column,
                sql.any { it == "ALTER TABLE edit_log ADD COLUMN $column REAL" }
            )
        }
        // علامة المجموع القديم بقيمة افتراضية صفر للصفوف الجديدة
        assertTrue(
            sql.contains(
                "ALTER TABLE grades ADD COLUMN legacyTotalOnly INTEGER NOT NULL DEFAULT 0"
            )
        )
        // كل مرصود قديم (بما فيه الممسوح) يبقى مجموعًا معلَّمًا، والغياب لا يُعلَّم
        assertTrue(
            sql.any {
                it.startsWith("UPDATE grades SET legacyTotalOnly = 1") &&
                    it.contains("value IS NOT NULL") && it.contains("isAbsent = 0")
            }
        )
        // سجل التعديلات: علامة لعمليات الدرجات فقط لا للمتوسط اليدوي
        assertTrue(
            sql.any {
                it.startsWith("UPDATE edit_log SET oldLegacyTotalOnly = 1") &&
                    it.contains("week IS NOT NULL")
            }
        )
        assertTrue(
            sql.any {
                it.startsWith("UPDATE edit_log SET newLegacyTotalOnly = 1") &&
                    it.contains("week IS NOT NULL")
            }
        )
        // لا حذف ولا إسقاط ولا إعادة كتابة قيمة قديمة في الهجرة كلها
        for (statement in sql) {
            val upper = statement.uppercase()
            assertFalse(statement, upper.contains("DROP"))
            assertFalse(statement, upper.contains("DELETE"))
            assertFalse(statement, upper.contains("SET VALUE"))
        }
    }

    private fun grade(
        value: Double?,
        isAbsent: Boolean = false,
        deletedAt: Long? = null,
        assessment: Double? = null,
        homework: Double? = null,
        attendance: Double? = null,
        legacy: Boolean = false
    ) = GradeEntity(
        id = 1, studentId = 1, week = 5, value = value, isAbsent = isAbsent,
        updatedAt = 100L, deletedAt = deletedAt,
        assessmentScore = assessment, homeworkScore = homework,
        attendanceScore = attendance, legacyTotalOnly = legacy
    )

    @Test
    fun `تحويل صف الخانات والمجموع القديم والغياب والممسوح`() {
        val components = grade(
            value = 35.0, assessment = 15.0, homework = 10.0, attendance = 10.0
        ).toWeekGrade()
        assertEquals(
            ComponentScores(assessment = 15.0, homework = 10.0, attendance = 10.0),
            components.components
        )
        assertEquals(35.0, components.effectiveValue, 1e-9)
        assertFalse(components.isLegacyTotalOnly)

        // مجموع قديم معلَّم من الهجرة
        val legacy = grade(value = 33.0, legacy = true).toWeekGrade()
        assertTrue(legacy.isLegacyTotalOnly)
        assertEquals(33.0, legacy.legacyTotal!!, 1e-9)
        assertTrue(legacy.components.isEmpty)

        // قيمة بلا خانات وبلا علامة (صف كتبته واجهة قديمة) مجموع قديم دفاعيًا
        val unmarked = grade(value = 33.0).toWeekGrade()
        assertTrue(unmarked.isLegacyTotalOnly)
        assertEquals(GradeState.Recorded(33.0), grade(value = 33.0).toGradeState())

        val absent = grade(value = null, isAbsent = true).toWeekGrade()
        assertTrue(absent.isAbsent)
        assertEquals(GradeState.Absent, absent.toGradeState())

        // ممسوح بخاناته يبقى محفوظًا للاسترجاع ومستبعدًا من المتوسط
        val deleted = grade(
            value = 25.0, deletedAt = 200L, assessment = 15.0, homework = 10.0
        ).toWeekGrade()
        assertTrue(deleted.isDeleted)
        assertEquals(15.0, deleted.components.assessment!!, 1e-9)
        assertEquals(0.0, deleted.effectiveValue, 1e-9)

        // صف نشط فارغ دفاعيًا غير مرصود
        assertEquals(WeekGrade.UNRECORDED, grade(value = null).toWeekGrade())
    }

    @Test
    fun `حقول التخزين من حالة الأسبوع وحالة المجموع`() {
        val fields = WeekGrade(
            components = ComponentScores(assessment = 15.0, attendance = 9.5)
        ).toGradeFields()!!
        assertEquals(24.5, fields.value!!, 1e-9) // مجموع الحاضر تلقائيًا
        assertEquals(15.0, fields.assessmentScore!!, 1e-9)
        assertNull(fields.homeworkScore)
        assertEquals(9.5, fields.attendanceScore!!, 1e-9)
        assertFalse(fields.legacyTotalOnly)
        assertFalse(fields.isAbsent)

        val legacy = GradeState.Recorded(33.0).toGradeFields()!!
        assertEquals(33.0, legacy.value!!, 1e-9)
        assertTrue(legacy.legacyTotalOnly)
        assertNull(legacy.assessmentScore)

        val absent = GradeState.Absent.toGradeFields()!!
        assertNull(absent.value)
        assertTrue(absent.isAbsent)

        assertNull(GradeState.Unrecorded.toGradeFields())
        assertNull(GradeState.Deleted.toGradeFields())
    }
}
