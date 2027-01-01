package com.rasd.assistant.export

import com.rasd.assistant.domain.AverageRounding
import com.rasd.assistant.domain.GradeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * اختبارات منطق النسخ الاحتياطي النقي.
 * تحويل JSON نفسه (org.json) غير متاح في اختبار JVM العادي لأنه مدمج
 * في أندرويد فقط، فيُتحقق منه على الجهاز/CI بأدوات أندرويد لاحقًا؛
 * هنا تُختبر البصمة والضغط والتحقق والدمج والمعاينة.
 */
class BackupCoreTest {

    private fun backup(
        exportedAt: Long = 1000L,
        gradeValue: Double = 20.0,
        gradeUpdatedAt: Long = 100L,
        className: String = "3-1",
        classUpdatedAt: Long = 100L,
        settings: Map<String, String> = mapOf("ttsSpeed" to "1.0"),
        settingsUpdatedAt: Long = 100L,
        logs: List<EditLogExportData> = emptyList()
    ): BackupData = BackupData(
        schemaVersion = BackupCore.CURRENT_SCHEMA_VERSION,
        exportedAtMillis = exportedAt,
        classes = listOf(
            BackupClass(
                id = "c1", name = className, maxScore = 40.0,
                updatedAtMillis = classUpdatedAt,
                students = listOf(
                    BackupStudent(
                        id = "s1", name = "أحمد محمد", seatNumber = 1,
                        updatedAtMillis = 100L,
                        grades = listOf(
                            BackupGrade(2, GradeState.Recorded(gradeValue), gradeUpdatedAt),
                            BackupGrade(3, GradeState.Absent, 100L)
                        )
                    )
                )
            )
        ),
        editLogs = logs,
        settings = settings,
        settingsUpdatedAtMillis = settingsUpdatedAt
    )

    @Test
    fun `بصمة SHA256 معروفة القيمة والتحقق منها`() {
        // متجه اختبار قياسي: SHA256("abc")
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            BackupCore.sha256Hex("abc".toByteArray(Charsets.UTF_8))
        )
        val payload = "{\"classes\":[]}".toByteArray(Charsets.UTF_8)
        val checksum = BackupCore.sha256Hex(payload)
        assertTrue(BackupCore.verifyChecksum(payload, checksum))
        assertTrue(BackupCore.verifyChecksum(payload, checksum.uppercase()))
        // أي عبث بالمحتوى يكسر البصمة
        assertFalse(BackupCore.verifyChecksum(payload + 1, checksum))
        assertFalse(BackupCore.verifyChecksum(payload, "0".repeat(64)))
    }

    @Test
    fun `ضغط GZIP وفكه بنص عربي`() {
        val original = "نسخة احتياطية — أحمد محمد ٢٠".repeat(50).toByteArray(Charsets.UTF_8)
        val compressed = BackupCore.gzip(original)
        assertTrue(BackupCore.isGzip(compressed))
        assertFalse(BackupCore.isGzip(original))
        assertTrue(original.contentEquals(BackupCore.gunzip(compressed)))
    }

    @Test
    fun `فك ضغط التالف يرفض برسالة عربية`() {
        try {
            BackupCore.gunzip("ليس ملفًا مضغوطًا".toByteArray(Charsets.UTF_8))
            fail("كان يجب رفض الملف التالف")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("تالف"))
        }
        // سقف الحجم يوقف فك ضغط متضخم
        val big = BackupCore.gzip(ByteArray(100_000))
        try {
            BackupCore.gunzip(big, maxBytes = 1000)
            fail("كان يجب إيقاف فك الضغط المتجاوز للسقف")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("كبير"))
        }
    }

    @Test
    fun `إصدارات المخطط المدعومة فقط`() {
        assertTrue(BackupCore.isSupportedSchema(1)) // قديمة بمجموع فقط
        assertTrue(BackupCore.isSupportedSchema(2)) // خانات ثلاث
        assertEquals(2, BackupCore.CURRENT_SCHEMA_VERSION)
        assertFalse(BackupCore.isSupportedSchema(0))
        assertFalse(BackupCore.isSupportedSchema(99))
        try {
            BackupCore.validate(backup().copy(schemaVersion = 99))
            fail("كان يجب رفض إصدار غير مدعوم")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("غير مدعوم"))
        }
    }

    @Test
    fun `التحقق يرفض أسبوعًا خارج 1 إلى 52 ودرجة فوق النهاية وتكرارًا`() {
        // أسبوع 6 خارج القائمة الافتراضية لكنه داخل 1..52: درجة محفوظة
        // لأسبوع محذوف من الإعدادات، لا تُرفض ولا تُسقط (اختبار مستقل أسفل).
        val badWeek = backup().let { data ->
            data.copy(classes = data.classes.map { cls ->
                cls.copy(students = cls.students.map { student ->
                    student.copy(grades = listOf(BackupGrade(53, GradeState.Recorded(10.0))))
                })
            })
        }
        assertBackupRejected(badWeek)

        assertBackupRejected(backup(gradeValue = 45.0)) // فوق النهاية العظمى 40
        assertBackupRejected(backup(gradeValue = 18.25)) // ليست بخطوة نصف

        val duplicated = backup().let { data ->
            data.copy(classes = data.classes + data.classes)
        }
        assertBackupRejected(duplicated)
    }

    private fun assertBackupRejected(data: BackupData) {
        try {
            BackupCore.validate(data)
            fail("كان يجب رفض النسخة التالفة")
        } catch (expected: BackupException) {
            // متوقع
        }
    }

    @Test
    fun `الدمج الأحدث يفوز في الدرجة والفصل والإعدادات`() {
        val current = backup(gradeValue = 20.0, gradeUpdatedAt = 100L)
        val incomingNewer = backup(
            exportedAt = 2000L, gradeValue = 25.0, gradeUpdatedAt = 200L,
            className = "3-1 معدّل", classUpdatedAt = 200L,
            settings = mapOf("ttsSpeed" to "1.25"), settingsUpdatedAt = 200L
        )
        val merged = BackupCore.merge(current, incomingNewer)
        val cls = merged.classes.single()
        assertEquals("3-1 معدّل", cls.name)
        val grade = cls.students.single().grades.first { it.week == 2 }
        assertEquals(GradeState.Recorded(25.0), grade.state)
        assertEquals("1.25", merged.settings["ttsSpeed"])
        assertEquals(2000L, merged.exportedAtMillis)

        // الوارد الأقدم لا يطغى على الحالي
        val incomingOlder = backup(
            gradeValue = 5.0, gradeUpdatedAt = 50L,
            className = "اسم قديم", classUpdatedAt = 50L,
            settings = mapOf("ttsSpeed" to "0.5"), settingsUpdatedAt = 50L
        )
        val kept = BackupCore.merge(current, incomingOlder)
        assertEquals("3-1", kept.classes.single().name)
        assertEquals(
            GradeState.Recorded(20.0),
            kept.classes.single().students.single().grades.first { it.week == 2 }.state
        )
        assertEquals("1.0", kept.settings["ttsSpeed"])

        // التعادل الزمني يُبقي الحالي
        val tie = BackupCore.merge(current, backup(gradeValue = 30.0, gradeUpdatedAt = 100L))
        assertEquals(
            GradeState.Recorded(20.0),
            tie.classes.single().students.single().grades.first { it.week == 2 }.state
        )
    }

    @Test
    fun `الدمج يضيف الجديد ويوحد سجل التعديلات`() {
        val log1 = EditLogExportData(id = "l1", timestampMillis = 10L, action = "تعديل")
        val log2 = EditLogExportData(id = "l2", timestampMillis = 20L, action = "مسح")
        val current = backup(logs = listOf(log1))
        val incoming = backup(logs = listOf(log1, log2)).let { data ->
            data.copy(
                classes = data.classes + BackupClass(
                    id = "c2", name = "3-2", maxScore = 40.0,
                    students = listOf(BackupStudent(id = "s9", name = "طالب جديد"))
                )
            )
        }
        val merged = BackupCore.merge(current, incoming)
        assertEquals(listOf("3-1", "3-2"), merged.classes.map { it.name })
        assertEquals(listOf("l1", "l2"), merged.editLogs.map { it.id })
    }

    @Test
    fun `الاستبدال يحل محل الحالي كاملًا والمعاينة تعدّ بدقة`() {
        val current = backup()
        val incoming = backup(exportedAt = 5000L, className = "فصل آخر")
        val replaced = BackupCore.applyImport(current, incoming, BackupImportMode.REPLACE)
        assertEquals("فصل آخر", replaced.classes.single().name)
        assertEquals(5000L, replaced.exportedAtMillis)

        val preview = BackupCore.preview(incoming, current)
        assertEquals(2, preview.schemaVersion)
        assertEquals(5000L, preview.exportedAtMillis)
        assertEquals(listOf("فصل آخر"), preview.classNames)
        assertEquals(1, preview.studentCount)
        assertEquals(2, preview.gradeCount)
        assertEquals(0, preview.editLogCount)
        assertEquals(1, preview.conflictingClassCount) // نفس معرّف الفصل c1

        val previewNoCurrent = BackupCore.preview(incoming)
        assertEquals(0, previewNoCurrent.conflictingClassCount)
    }

    @Test
    fun `درجة أسبوع غير مسموح حاليًا تنجو من التحقق والدمج وقائمة الأسابيع في الإعدادات`() {
        // درجة أسبوع 6 (خارج الافتراضية) + قائمة مخصصة في الإعدادات
        val withDisallowedWeek = backup(
            settings = mapOf(BackupCore.SETTING_ALLOWED_WEEKS to "2,3,4"),
            settingsUpdatedAt = 200L
        ).let { data ->
            data.copy(classes = data.classes.map { cls ->
                cls.copy(students = cls.students.map { student ->
                    student.copy(
                        grades = student.grades +
                            BackupGrade(6, GradeState.Recorded(33.0), 150L)
                    )
                })
            })
        }
        BackupCore.validate(withDisallowedWeek) // لا يرمي
        assertEquals(
            listOf(2, 3, 4),
            BackupCore.allowedWeeksSetting(withDisallowedWeek.settings)
        )
        assertEquals(null, BackupCore.allowedWeeksSetting(emptyMap()))

        // الدمج مع نسخة أحدث بلا درجة الأسبوع 6 لا يسقطها،
        // وقائمة الأسابيع تأتي من الإعدادات الأحدث
        val merged = BackupCore.merge(
            withDisallowedWeek,
            backup(gradeValue = 25.0, gradeUpdatedAt = 300L)
        )
        val grades = merged.classes.single().students.single().grades
        assertEquals(listOf(2, 3, 6), grades.map { it.week })
        assertEquals(
            GradeState.Recorded(33.0),
            grades.first { it.week == 6 }.state
        )
        assertEquals("2,3,4", merged.settings[BackupCore.SETTING_ALLOWED_WEEKS])

        // قائمة أسابيع فاسدة في الإعدادات تُرفض كنسخة تالفة
        assertBackupRejected(
            backup(settings = mapOf(BackupCore.SETTING_ALLOWED_WEEKS to "4,2,2"))
        )
        assertBackupRejected(
            backup(settings = mapOf(BackupCore.SETTING_ALLOWED_WEEKS to ""))
        )
        assertBackupRejected(
            backup(settings = mapOf(BackupCore.SETTING_ALLOWED_WEEKS to "2,99"))
        )
    }

    @Test
    fun `المتوسط اليدوي والمقسوم عليه والتقريب في النسخة والدمج`() {
        fun withOverride(
            data: BackupData,
            value: Double?,
            updatedAt: Long
        ): BackupData = data.copy(classes = data.classes.map { cls ->
            cls.copy(students = cls.students.map { student ->
                student.copy(
                    averageOverride = value,
                    averageOverrideUpdatedAtMillis = updatedAt
                )
            })
        })

        val current = withOverride(
            backup(
                settings = mapOf(
                    BackupCore.SETTING_DIVISOR_OVERRIDE to "10",
                    BackupCore.SETTING_AVERAGE_ROUNDING to "HALF"
                ),
                settingsUpdatedAt = 200L
            ),
            value = 18.5, updatedAt = 150L
        )
        BackupCore.validate(current) // لا يرمي
        assertEquals(10, BackupCore.divisorOverrideSetting(current.settings))
        assertEquals(
            AverageRounding.HALF,
            BackupCore.averageRoundingSetting(current.settings)
        )
        // غياب المفاتيح = غير محدد، والفارغ = تلقائي صراحة
        assertEquals(null, BackupCore.divisorOverrideSetting(emptyMap()))
        assertEquals(
            null,
            BackupCore.divisorOverrideSetting(
                mapOf(BackupCore.SETTING_DIVISOR_OVERRIDE to "")
            )
        )
        assertEquals(null, BackupCore.averageRoundingSetting(emptyMap()))

        // override أحدث يفوز، وإعدادات أحدث تحمل مقسومًا وتقريبًا جديدين
        val incoming = withOverride(
            backup(
                settings = mapOf(
                    BackupCore.SETTING_DIVISOR_OVERRIDE to "",
                    BackupCore.SETTING_AVERAGE_ROUNDING to "INTEGER"
                ),
                settingsUpdatedAt = 300L
            ),
            value = 20.0, updatedAt = 250L
        )
        val merged = BackupCore.merge(current, incoming)
        val student = merged.classes.single().students.single()
        assertEquals(20.0, student.averageOverride!!, 1e-9)
        assertEquals("", merged.settings[BackupCore.SETTING_DIVISOR_OVERRIDE])
        assertEquals(
            AverageRounding.INTEGER,
            BackupCore.averageRoundingSetting(merged.settings)
        )

        // إلغاء الـoverride بوقت أحدث يفوز على القيمة الأقدم
        val cleared = BackupCore.merge(
            merged,
            withOverride(backup(), value = null, updatedAt = 400L)
        )
        assertEquals(
            null,
            cleared.classes.single().students.single().averageOverride
        )

        // قيم فاسدة تُرفض كنسخة تالفة
        assertBackupRejected(withOverride(backup(), value = -1.0, updatedAt = 1L))
        assertBackupRejected(
            backup(settings = mapOf(BackupCore.SETTING_DIVISOR_OVERRIDE to "0"))
        )
        assertBackupRejected(
            backup(settings = mapOf(BackupCore.SETTING_DIVISOR_OVERRIDE to "عشرة"))
        )
        assertBackupRejected(
            backup(settings = mapOf(BackupCore.SETTING_AVERAGE_ROUNDING to "BOGUS"))
        )
    }
}
