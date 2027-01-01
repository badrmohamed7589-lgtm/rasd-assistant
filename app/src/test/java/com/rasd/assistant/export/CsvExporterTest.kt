package com.rasd.assistant.export

import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.GradeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvExporterTest {

    private fun text(bytes: ByteArray): String =
        String(bytes.copyOfRange(3, bytes.size), Charsets.UTF_8)

    @Test
    fun `يبدأ بـ BOM لقراءة Excel للعربية`() {
        val bytes = CsvExporter.exportClassCsv(ExportTestFixtures.classData)
        assertEquals(0xEF.toByte(), bytes[0])
        assertEquals(0xBB.toByte(), bytes[1])
        assertEquals(0xBF.toByte(), bytes[2])
    }

    @Test
    fun `كشف الفصل رؤوس عربية واثنا عشر أسبوعًا`() {
        val lines = text(CsvExporter.exportClassCsv(ExportTestFixtures.classData))
            .split("\r\n")
        val header = lines[0].split(",")
        assertEquals(
            listOf("م", "الاسم") +
                listOf(2, 3, 4, 5, 7, 8, 9, 10, 11, 13, 14, 15).map { "أسبوع $it" } +
                listOf("المجموع", "المتوسط (÷12)", "المتوسط المرصود", "عدد الغياب"),
            header
        )
        assertEquals(18, header.size)
    }

    @Test
    fun `رموز الغياب وغير المرصود والممسوح والمتوسطات`() {
        val lines = text(CsvExporter.exportClassCsv(ExportTestFixtures.classData))
            .split("\r\n")
        val ahmed = lines[1].split(",")
        assertEquals("1", ahmed[0])
        assertEquals("أحمد محمد", ahmed[1])
        assertEquals("20", ahmed[2])   // أسبوع 2 مرصود
        assertEquals("غ", ahmed[3])    // أسبوع 3 غياب
        assertEquals("—", ahmed[4])    // أسبوع 4 ممسوح
        assertEquals("—", ahmed[5])    // أسبوع 5 غير مرصود
        assertEquals("20", ahmed[14])  // المجموع
        assertEquals("1.67", ahmed[15]) // 20 ÷ 12
        assertEquals("10.00", ahmed[16]) // (20+0) ÷ 2 مرصود
        assertEquals("1", ahmed[17])   // عدد الغياب

        val sara = lines[2].split(",")
        assertEquals("39.5", sara[2])
        assertEquals("40", sara[13])   // أسبوع 15
        assertEquals("79.5", sara[14])
        assertEquals("6.63", sara[15]) // 79.5 ÷ 12 = 6.625 تُقرَّب لرقمين
    }

    @Test
    fun `لا مرصود بعد فالمتوسط المرصود شرطة`() {
        val data = ExportTestFixtures.classData.copy(
            students = listOf(StudentExportData(id = "x", name = "طالب جديد"))
        )
        val row = text(CsvExporter.exportClassCsv(data)).split("\r\n")[1].split(",")
        assertEquals("0", row[14])
        assertEquals("0.00", row[15])
        assertEquals("—", row[16])
        assertEquals("0", row[17])
    }

    @Test
    fun `اقتباس الفواصل وعلامات التنصيص وحماية الصيغ`() {
        val tricky = StudentExportData(
            id = "t", name = "أحمد, \"الكبير\"",
            grades = mapOf(2 to GradeState.Recorded(10.0))
        )
        val csv = text(
            CsvExporter.exportClassCsv(
                ExportTestFixtures.classData.copy(students = listOf(tricky))
            )
        )
        assertTrue(csv.contains("\"أحمد, \"\"الكبير\"\"\""))
        assertEquals("'=SUM(A1)", CsvExporter.escapeCell("=SUM(A1)"))
        assertEquals("أحمد", CsvExporter.escapeCell("أحمد"))
    }

    @Test
    fun `تقرير الطالب عمودي بملخصه`() {
        val csv = text(
            CsvExporter.exportStudentCsv(ExportTestFixtures.classData, ExportTestFixtures.ahmed)
        )
        assertTrue(csv.contains("الاسم,أحمد محمد"))
        assertTrue(csv.contains("الفصل,3-1"))
        assertTrue(csv.contains("النهاية العظمى,40"))
        assertTrue(csv.contains("أسبوع 2,20"))
        assertTrue(csv.contains("أسبوع 3,غ"))
        assertTrue(csv.contains("أسبوع 15,—"))
        assertTrue(csv.contains("المجموع,20"))
        assertTrue(csv.contains("المتوسط (÷12),1.67"))
        assertTrue(csv.contains("المتوسط المرصود,10.00"))
        assertTrue(csv.contains("عدد الغياب,1"))
    }

    @Test
    fun `سجل التعديلات برؤوسه وقيمه`() {
        val lines = text(CsvExporter.exportEditLogCsv(ExportTestFixtures.logs)).split("\r\n")
        assertEquals(
            "الوقت,الإجراء,الفصل,الطالب,الأسبوع,القيمة القديمة,القيمة الجديدة,المصدر",
            lines[0]
        )
        assertTrue(lines[1].contains("تعديل,3-1,أحمد محمد,2,18,20,صوت"))
        // أسبوع فارغ وقيمة جديدة فارغة يظهران شرطة
        assertTrue(lines[2].contains("مسح,3-1,سارة علي,—,غ,—,لمس"))
    }

    @Test
    fun `قائمة مخصصة ثلاثة أسابيع متوسط على ثلاثة واستبعاد خارجها`() {
        val lines = text(
            CsvExporter.exportClassCsv(ExportTestFixtures.customWeeksClassData)
        ).split("\r\n")
        val header = lines[0].split(",")
        assertEquals(
            listOf("م", "الاسم", "أسبوع 2", "أسبوع 3", "أسبوع 4",
                "المجموع", "المتوسط (÷3)", "المتوسط المرصود", "عدد الغياب"),
            header
        )
        val row = lines[1].split(",")
        assertEquals(9, row.size)
        assertEquals("30", row[2])    // أسبوع 2
        assertEquals("غ", row[3])     // أسبوع 3 غياب
        assertEquals("15", row[4])    // أسبوع 4
        assertEquals("45", row[5])    // درجتا 40 خارج القائمة مستبعدتان من المجموع
        assertEquals("15.00", row[6]) // 45 ÷ 3
        assertEquals("15.00", row[7]) // (30+0+15) ÷ 3 مرصود
        assertEquals("1", row[8])     // عدد الغياب

        // تقرير الطالب بنفس القائمة: لا أسبوع خارجها ووسم ÷3
        val studentCsv = text(
            CsvExporter.exportStudentCsv(
                ExportTestFixtures.customWeeksClassData,
                ExportTestFixtures.customWeeksStudent
            )
        )
        assertTrue(studentCsv.contains("أسبوع 4,15"))
        assertTrue(!studentCsv.contains("أسبوع 6"))
        assertTrue(!studentCsv.contains("أسبوع 15"))
        assertTrue(studentCsv.contains("المتوسط (÷3),15.00"))
    }

    @Test
    fun `مقسوم يدوي ومتوسط يدوي مميز وحاشية وتقريب نصف`() {
        val lines = text(
            CsvExporter.exportClassCsv(ExportTestFixtures.editableClassData)
        ).split("\r\n")
        // الوسم بالمقسوم الفعلي 5 رغم أن الأسابيع 3
        assertTrue(lines[0].contains("المتوسط (÷5)"))
        val row = lines[1].split(",")
        assertEquals("45", row[5])     // المجموع كما هو، الـoverride لا يمسّه
        assertEquals("18.5*", row[6])  // اليدوي يسبق المحسوب 9 ومميز بعلامة
        assertEquals("15", row[7])     // المرصود مقربًا لأقرب نصف بلا كسور زائدة
        assertEquals("* متوسط معدّل يدويًا", lines[2])

        val studentCsv = text(
            CsvExporter.exportStudentCsv(
                ExportTestFixtures.editableClassData,
                ExportTestFixtures.customWeeksStudent
            )
        )
        assertTrue(studentCsv.contains("المتوسط (÷5),18.5*"))
        assertTrue(studentCsv.contains("* متوسط معدّل يدويًا"))
    }

    @Test
    fun `مقسوم يدوي بلا override وتقريب صحيح للعرض فقط`() {
        // أحمد مجموعه 20: ÷10 يدويًا = 2، وبتقريب صحيح يظهر 2
        // وسارة 79.5÷10=7.95 تظهر 8؛ المجموع نفسه لا يتغير
        val data = ExportTestFixtures.classData.copy(
            divisor = 10,
            rounding = AverageRounding.INTEGER
        )
        val lines = text(CsvExporter.exportClassCsv(data)).split("\r\n")
        assertTrue(lines[0].contains("المتوسط (÷10)"))
        val ahmed = lines[1].split(",")
        assertEquals("20", ahmed[14])
        assertEquals("2", ahmed[15])
        assertEquals("10", ahmed[16]) // المرصود صحيحًا
        val sara = lines[2].split(",")
        assertEquals("79.5", sara[14])
        assertEquals("8", sara[15])   // 7.95 لأقرب صحيح
        // بلا override لا حاشية
        assertTrue(lines.none { it.contains("معدّل يدويًا") })
    }
}
