package com.rasd.assistant.export

import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.ComponentScores
import com.rasd.assistant.domain.GradeState
import com.rasd.assistant.domain.WeekGrade

/** بيانات عينة مشتركة لاختبارات التصدير. */
object ExportTestFixtures {

    // أحمد: مجموع قديم 20 بلا خانات في أسبوع 2، غائب أسبوع 3، ممسوح أسبوع 4، والباقي غير مرصود
    // المجموع 20، المتوسط ÷12 = 1.67، المرصود (20+0)/2 = 10.00، غياب 1
    val ahmed = StudentExportData(
        id = "s1",
        name = "أحمد محمد",
        seatNumber = 1,
        grades = mapOf(
            2 to GradeState.Recorded(20.0),
            3 to GradeState.Absent,
            4 to GradeState.Deleted
        )
    )

    // سارة: أسبوع 2 بخاناته (19.5 + 10 + 10 = 39.5)، وأسبوع 15 مجموع قديم 40
    val sara = StudentExportData(
        id = "s2",
        name = "سارة علي",
        seatNumber = 2,
        grades = mapOf(15 to GradeState.Recorded(40.0)),
        weekGrades = mapOf(
            2 to WeekGrade(
                components = ComponentScores(
                    assessment = 19.5, homework = 10.0, attendance = 10.0
                )
            )
        )
    )

    val classData = ClassExportData(
        classId = "c1",
        className = "3-1",
        maxScore = 40.0,
        students = listOf(ahmed, sara),
        schoolName = "مدرسة النور",
        periodLabel = "الفصل الدراسي الأول"
    )

    // قائمة مخصصة 3 أسابيع: 30 في 2، غائب 3، 15 في 4، ودرجتا 40 في
    // أسبوعين خارج القائمة (6 و15) محفوظتان لكن مستبعدتان من التصدير.
    // المجموع 45، المتوسط ÷3 = 15.00، المرصود (30+0+15)/3 = 15.00، غياب 1
    val customWeeksStudent = StudentExportData(
        id = "s3",
        name = "طالب مخصص",
        seatNumber = 3,
        grades = mapOf(
            2 to GradeState.Recorded(30.0),
            3 to GradeState.Absent,
            4 to GradeState.Recorded(15.0),
            6 to GradeState.Recorded(40.0),
            15 to GradeState.Recorded(40.0)
        )
    )

    val customWeeksClassData = classData.copy(
        students = listOf(customWeeksStudent),
        allowedWeeks = listOf(2, 3, 4)
    )

    // كل قابل للتعديل: 3 أسابيع لكن المقسوم عليه يدوي 5، ومتوسط يدوي
    // 18.5 يسبق المحسوب (45÷5=9)، وتقريب لأقرب نصف.
    val editableClassData = customWeeksClassData.copy(
        divisor = 5,
        averageOverrides = mapOf("s3" to 18.5),
        rounding = AverageRounding.HALF
    )

    val logs = listOf(
        EditLogExportData(
            id = "l1", timestampMillis = 1_700_000_000_000L, action = "تعديل",
            className = "3-1", studentName = "أحمد محمد", week = 2,
            oldValue = "18", newValue = "20", component = "تقييم", source = "صوت"
        ),
        EditLogExportData(
            id = "l2", timestampMillis = 1_700_000_060_000L, action = "مسح",
            className = "3-1", studentName = "سارة علي", week = null,
            oldValue = "غ", newValue = "", source = "لمس"
        )
    )
}
