package com.rasd.assistant.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * قاعدة Room الوحيدة في التطبيق (أوفلاين 100%، ملف محلي rasd.db).
 *
 * - WAL مفعّل: كتابات الإملاء المتتابعة لا تحجب القراءة، والانهيار أثناء كتابة
 *   لا يفسد الملف.
 * - exportSchema = false حتى الآن (لم يُفعَّل بعد؛ أول ترقية مخطط هي
 *   1←2 للخانات الثلاث، عباراتها في RasdMigrations ومختبَرة منطقيًا).
 *   تفعيله وحفظ ملفات المخطط لاختبار ترحيل على قاعدة حقيقية عمل لاحق
 *   يحتاج تعديل build.gradle، خارج نطاق هذه الترقية.
 * - ممنوع fallbackToDestructiveMigration منعًا باتًا: درجات بدر لا تُمحى
 *   بصمت عند ترقية فاشلة، بل يفشل الفتح بصوت عالٍ ويُصلَح الترحيل.
 */
@Database(
    entities = [
        ClassEntity::class,
        StudentEntity::class,
        GradeEntity::class,
        EditLogEntity::class,
        SettingsEntity::class,
        AverageOverrideEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class RasdDatabase : RoomDatabase() {

    abstract fun classDao(): ClassDao
    abstract fun studentDao(): StudentDao
    abstract fun gradeDao(): GradeDao
    abstract fun editLogDao(): EditLogDao
    abstract fun settingsDao(): SettingsDao
    abstract fun averageOverrideDao(): AverageOverrideDao

    companion object {

        /**
         * ترحيل 1 ← 2: ثلاث خانات لكل أسبوع (تقييم 20 + واجب 10 +
         * مواظبة 10 = مجموع 40) مع حفظ القديم مجموعًا بلا خانات
         * معلَّمًا بـlegacyTotalOnly. العبارات في [RasdMigrations]
         * نقية ومختبَرة منطقيًا؛ لا حذف ولا تغيير قيمة قديمة.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                RasdMigrations.MIGRATION_1_2_SQL.forEach { db.execSQL(it) }
            }
        }

        @Volatile
        private var instance: RasdDatabase? = null

        /** نسخة وحيدة على مستوى العملية، بسياق التطبيق لا سياق شاشة. */
        fun getInstance(context: Context): RasdDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    RasdDatabase::class.java,
                    "rasd.db"
                )
                    .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
    }
}
