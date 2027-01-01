package com.rasd.assistant.data

/**
 * عبارات SQL للهجرات، نقية بلا أندرويد/Room حتى تُختبر منطقيًا بوحدة JVM
 * (لا Java محليًا لتشغيل Room فعليًا؛ التنفيذ الحقيقي في CI/الجهاز).
 * [RasdDatabase] ينفذها بالترتيب داخل Migration.
 */
object RasdMigrations {

    /**
     * هجرة 1 ← 2: ترقية الرصد لثلاث خانات لكل أسبوع
     * (تقييم أسبوعي 20 + كراس واجب 10 + مواظبة وسلوك 10 = مجموع 40).
     *
     * حفظ القديم: لا صف يُحذف ولا قيمة تتغير. أعمدة الخانات الجديدة
     * nullable وتبقى null في الصفوف القديمة، و[value] القديم يبقى هو
     * مجموع الأسبوع كما هو، وتُضبط علامة legacyTotalOnly = 1 لكل صف
     * مرصود قديم (value غير null وغير غائب، بما فيه الممسوح ناعمًا
     * لاسترجاعه بنفس معناه) توثيقًا أنه «مجموع بلا خانات» لا يُوزَّع
     * على الخانات تخمينًا. صفوف الغياب تبقى غيابًا بلا علامة.
     * سجل التعديلات يأخذ أعمدة خانات قبل/بعد null للعمليات القديمة،
     * وعلامة مجموع قديم حيث كانت القيمة مجموعًا مرصودًا، فيعمل
     * التراجع/الاسترجاع عن عمليات ما قبل الترقية كما كان.
     */
    val MIGRATION_1_2_SQL: List<String> = listOf(
        "ALTER TABLE grades ADD COLUMN assessmentScore REAL",
        "ALTER TABLE grades ADD COLUMN homeworkScore REAL",
        "ALTER TABLE grades ADD COLUMN attendanceScore REAL",
        "ALTER TABLE grades ADD COLUMN legacyTotalOnly INTEGER NOT NULL DEFAULT 0",
        "UPDATE grades SET legacyTotalOnly = 1 " +
            "WHERE value IS NOT NULL AND isAbsent = 0",
        "ALTER TABLE edit_log ADD COLUMN oldAssessmentScore REAL",
        "ALTER TABLE edit_log ADD COLUMN oldHomeworkScore REAL",
        "ALTER TABLE edit_log ADD COLUMN oldAttendanceScore REAL",
        "ALTER TABLE edit_log ADD COLUMN oldLegacyTotalOnly INTEGER",
        "ALTER TABLE edit_log ADD COLUMN newAssessmentScore REAL",
        "ALTER TABLE edit_log ADD COLUMN newHomeworkScore REAL",
        "ALTER TABLE edit_log ADD COLUMN newAttendanceScore REAL",
        "ALTER TABLE edit_log ADD COLUMN newLegacyTotalOnly INTEGER",
        // عمليات الدرجات فقط (week غير null): قيم المتوسط اليدوي
        // AVERAGE_OVERRIDE بلا أسبوع ليست مجموع أسبوع فلا علامة لها.
        "UPDATE edit_log SET oldLegacyTotalOnly = 1 " +
            "WHERE week IS NOT NULL AND oldValue IS NOT NULL " +
            "AND (oldIsAbsent IS NULL OR oldIsAbsent = 0)",
        "UPDATE edit_log SET newLegacyTotalOnly = 1 " +
            "WHERE week IS NOT NULL AND newValue IS NOT NULL " +
            "AND (newIsAbsent IS NULL OR newIsAbsent = 0)"
    )
}
