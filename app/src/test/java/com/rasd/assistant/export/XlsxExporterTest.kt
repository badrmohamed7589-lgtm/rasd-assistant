package com.rasd.assistant.export

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document

class XlsxExporterTest {

    /** فك الحزمة إلى خريطة مسار←نص، مع التحقق أن ZIP صالح أصلًا. */
    private fun unzip(bytes: ByteArray): Map<String, String> {
        val entries = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = String(zip.readBytes(), Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        return entries
    }

    private fun parseXml(xml: String): Document =
        DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))

    @Test
    fun `حزمة ZIP كاملة وكل XML فيها سليم البنية`() {
        val entries = unzip(XlsxExporter.exportClassXlsx(ExportTestFixtures.classData))
        assertEquals(
            setOf(
                "[Content_Types].xml", "_rels/.rels", "docProps/core.xml",
                "xl/workbook.xml", "xl/_rels/workbook.xml.rels",
                "xl/styles.xml", "xl/worksheets/sheet1.xml"
            ),
            entries.keys
        )
        for ((path, xml) in entries) {
            parseXml(xml) // يرمي استثناء إن لم يكن XML سليمًا
            assertTrue(path, xml.startsWith("<?xml"))
        }
    }

    @Test
    fun `الورقة RTL مع تجميد الصف الأول`() {
        val sheet = unzip(XlsxExporter.exportClassXlsx(ExportTestFixtures.classData))
            .getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("rightToLeft=\"1\""))
        assertTrue(sheet.contains("<pane ySplit=\"1\" topLeftCell=\"A2\""))
        assertTrue(sheet.contains("state=\"frozen\""))
        assertTrue(sheet.contains("orientation=\"landscape\""))
        assertTrue(sheet.contains("fitToWidth=\"1\""))
    }

    @Test
    fun `درجات رقمية ورموز نصية ومتوسطات رقمية`() {
        val sheet = unzip(XlsxExporter.exportClassXlsx(ExportTestFixtures.classData))
            .getValue("xl/worksheets/sheet1.xml")
        // رؤوس عربية inlineStr
        assertTrue(sheet.contains("أسبوع 2 تقييم (20)"))
        assertTrue(sheet.contains("أسبوع 2 واجب (10)"))
        assertTrue(sheet.contains("أسبوع 2 مواظبة (10)"))
        assertTrue(sheet.contains("أسبوع 2 مجموع (40)"))
        // خانات سارة رقمية ومجموعها التلقائي، وحاشية مجموع أحمد القديم
        assertTrue(sheet.contains("<v>19.5</v>"))
        assertTrue(sheet.contains("مجموع قديم قبل رصد الخانات"))
        assertTrue(sheet.contains("المتوسط (÷12)"))
        // درجة أحمد 20 ومجموعه ومتوسطه خلايا رقمية لا نصوص
        assertTrue(sheet.contains("<v>20</v>"))
        assertTrue(sheet.contains("<v>${20.0 / 12}</v>"))
        assertTrue(sheet.contains("<v>10</v>")) // المتوسط المرصود
        assertTrue(sheet.contains("<v>39.5</v>"))
        // الغياب وغير المرصود رمزان نصيان
        assertTrue(sheet.contains(">غ</t>"))
        assertTrue(sheet.contains(">—</t>"))
        // تنسيق المتوسط برقمين عشريين وتنسيق الدرجة بلا كسور زائدة
        val styles = unzip(XlsxExporter.exportClassXlsx(ExportTestFixtures.classData))
            .getValue("xl/styles.xml")
        assertTrue(styles.contains("formatCode=\"0.##\""))
        assertTrue(styles.contains("numFmtId=\"2\""))
    }

    @Test
    fun `هروب XML في الأسماء الشاذة`() {
        val tricky = ExportTestFixtures.classData.copy(
            students = listOf(
                StudentExportData(id = "t", name = "أحمد & <علي> \"الكبير\"")
            )
        )
        val entries = unzip(XlsxExporter.exportClassXlsx(tricky))
        val sheet = entries.getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("أحمد &amp; &lt;علي&gt; &quot;الكبير&quot;"))
        // وبعد فك XML يعود الاسم كما هو
        val text = parseXml(sheet).documentElement.textContent
        assertTrue(text.contains("أحمد & <علي> \"الكبير\""))
        assertEquals("&amp;&lt;&gt;&quot;&apos;", XlsxExporter.escapeXml("&<>\"'"))
        // محارف تحكم غير صالحة في XML تُحذف
        assertEquals("أب", XlsxExporter.escapeXml("أ\u0001ب"))
    }

    @Test
    fun `مصنف بورقتين وأسماء أوراق صالحة وفريدة`() {
        val entries = unzip(
            XlsxExporter.exportWorkbookXlsx(ExportTestFixtures.classData, ExportTestFixtures.logs)
        )
        assertTrue("xl/worksheets/sheet2.xml" in entries)
        val workbook = entries.getValue("xl/workbook.xml")
        assertTrue(workbook.contains("name=\"3-1\""))
        assertTrue(workbook.contains("name=\"سجل التعديلات\""))
        assertTrue(workbook.contains("_xlnm.Print_Titles"))

        // فصل اسمه كاسم ورقة السجل: تُميَّز الثانية بلاحقة
        val clash = ExportTestFixtures.classData.copy(className = "سجل التعديلات")
        val clashWorkbook = unzip(
            XlsxExporter.exportWorkbookXlsx(clash, ExportTestFixtures.logs)
        ).getValue("xl/workbook.xml")
        assertTrue(clashWorkbook.contains("name=\"سجل التعديلات\""))
        assertTrue(clashWorkbook.contains("name=\"سجل التعديلات (2)\""))

        // رموز ممنوعة وطول زائد في اسم الورقة
        assertEquals("3-1", XlsxExporter.sanitizeSheetName("3/1"))
        assertEquals(31, XlsxExporter.sanitizeSheetName("ا".repeat(50)).length)
        assertEquals("ورقة", XlsxExporter.sanitizeSheetName("  "))
    }

    @Test
    fun `تقرير طالب وسجل تعديلات منفصلين`() {
        val studentSheet = unzip(
            XlsxExporter.exportStudentXlsx(ExportTestFixtures.classData, ExportTestFixtures.ahmed)
        ).getValue("xl/worksheets/sheet1.xml")
        assertTrue(studentSheet.contains("تقرير طالب"))
        assertTrue(studentSheet.contains("أحمد محمد"))
        assertTrue(studentSheet.contains("النهاية العظمى"))
        assertTrue(studentSheet.contains("<mergeCell ref=\"A1:E1\"/>"))
        assertTrue(studentSheet.contains("تقييم (20)"))
        assertTrue(studentSheet.contains("مجموع (40)"))

        val logSheet = unzip(XlsxExporter.exportEditLogXlsx(ExportTestFixtures.logs))
            .getValue("xl/worksheets/sheet1.xml")
        assertTrue(logSheet.contains("الخانة"))
        assertTrue(logSheet.contains("القيمة القديمة"))
        assertTrue(logSheet.contains("تعديل"))
        assertTrue(logSheet.contains(">غ</t>"))
    }

    @Test
    fun `قائمة مخصصة ثلاثة أسابيع متوسط على ثلاثة واستبعاد خارجها`() {
        val sheet = unzip(
            XlsxExporter.exportClassXlsx(ExportTestFixtures.customWeeksClassData)
        ).getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("أسبوع 4"))
        assertTrue(sheet.contains("المتوسط (÷3)"))
        assertTrue(!sheet.contains("أسبوع 6"))
        assertTrue(!sheet.contains("أسبوع 15"))
        assertTrue(sheet.contains("<v>45</v>")) // المجموع بلا درجتي خارج القائمة
        assertTrue(sheet.contains("<v>15</v>")) // 45 ÷ 3
        assertTrue(!sheet.contains("<v>40</v>")) // درجة خارج القائمة لا تظهر

        val studentSheet = unzip(
            XlsxExporter.exportStudentXlsx(
                ExportTestFixtures.customWeeksClassData,
                ExportTestFixtures.customWeeksStudent
            )
        ).getValue("xl/worksheets/sheet1.xml")
        assertTrue(studentSheet.contains("المتوسط (÷3)"))
        assertTrue(!studentSheet.contains("أسبوع 15"))
    }

    @Test
    fun `مقسوم يدوي ومتوسط يدوي نصي مميز وحاشية`() {
        val sheet = unzip(
            XlsxExporter.exportClassXlsx(ExportTestFixtures.editableClassData)
        ).getValue("xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("المتوسط (÷5)"))
        assertTrue(sheet.contains(">18.5*</t>")) // اليدوي نص مميز لا رقم صامت
        assertTrue(sheet.contains("* متوسط معدّل يدويًا"))
        assertTrue(sheet.contains("<v>45</v>"))  // المجموع كما هو
        assertTrue(!sheet.contains("<v>9</v>"))  // المحسوب 45÷5 لا يظهر مكان اليدوي

        val studentSheet = unzip(
            XlsxExporter.exportStudentXlsx(
                ExportTestFixtures.editableClassData,
                ExportTestFixtures.customWeeksStudent
            )
        ).getValue("xl/worksheets/sheet1.xml")
        assertTrue(studentSheet.contains("المتوسط (÷5)"))
        assertTrue(studentSheet.contains(">18.5*</t>"))
        assertTrue(studentSheet.contains("* متوسط معدّل يدويًا"))
    }

    @Test
    fun `أحرف الأعمدة وتنسيق الأرقام`() {
        assertEquals("A", XlsxExporter.columnLetters(0))
        assertEquals("Z", XlsxExporter.columnLetters(25))
        assertEquals("AA", XlsxExporter.columnLetters(26))
        assertEquals("AB", XlsxExporter.columnLetters(27))
        assertEquals("20", XlsxExporter.formatNumber(20.0))
        assertEquals("39.5", XlsxExporter.formatNumber(39.5))
    }
}
