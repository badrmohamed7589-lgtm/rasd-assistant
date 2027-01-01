package com.rasd.assistant.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * تنظيف السلة اليومي: حذف فيزيائي للممسوح الأقدم من مدة الاحتفاظ في
 * الإعدادات (30 يومًا افتراضيًا) فقط، ولا شيء غيره. لا شبكة ولا مزامنة.
 * هذا هو الحذف الفيزيائي الوحيد لصفوف الدرجات في التطبيق كله.
 */
class TrashCleanupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val repository = RasdRepository(RasdDatabase.getInstance(applicationContext))
            repository.purgeExpiredTrash()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // فشل عابر (قاعدة مشغولة مثلًا): إعادة محاولة بتراجع WorkManager الافتراضي.
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "rasd_trash_cleanup_daily"

        /**
         * جدولة يومية وحيدة (KEEP: إعادة الاستدعاء عند كل بدء لا تكرر ولا
         * تصفّر الموعد). لا قيود شبكة — التطبيق أوفلاين — ولا شرط شحن،
         * فقط تجنب البطارية المنخفضة لأن المهمة غير عاجلة.
         */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<TrashCleanupWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
        }
    }
}
