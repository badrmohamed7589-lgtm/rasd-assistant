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
 * - exportSchema = false مؤقتًا في v1 حتى يستقر المخطط؛ قبل أول ترقية مخطط
 *   يُفعَّل التصدير وتُحفظ ملفات المخطط في المستودع لاختبار الترحيلات.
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
    version = 1,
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
         * هيكل ترحيل 1 ← 2: فارغ عمدًا الآن لأن النسخة الحالية 1 ولا مخطط v2 بعد.
         * قبل رفع version إلى 2 يجب ملؤه بخطوات SQL الفعلية واختباره على نسخة
         * من قاعدة v1 حقيقية؛ تركه فارغًا مع تغيير المخطط سيفشل فحص بصمة
         * المخطط عند الفتح — وهذا مقصود (فشل صريح لا فقد بيانات صامت).
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // لا خطوات بعد: يُملأ عند أول تغيير مخطط فعلي.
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
