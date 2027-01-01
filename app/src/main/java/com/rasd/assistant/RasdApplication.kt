package com.rasd.assistant

import android.app.Application
import com.rasd.assistant.data.RasdDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.rasd.assistant.data.RasdRepository
import com.rasd.assistant.data.TrashCleanupWorker

/**
 * نقطة تركيب التطبيق: قاعدة البيانات والمستودع وجدولة تنظيف السلة.
 * لا شبكة ولا تحليلات ولا خدمات خلفية عدا تنظيف السلة اليومي.
 */
class RasdApplication : Application() {

    val database: RasdDatabase by lazy { RasdDatabase.getInstance(this) }
    val repository: RasdRepository by lazy { RasdRepository(database) }

    override fun onCreate() {
        super.onCreate()
        TrashCleanupWorker.schedule(this)
        // بذر 3 فصول بنهاية عظمى 40 عند أول تشغيل فقط.
        CoroutineScope(Dispatchers.IO).launch { repository.ensureSeeded() }
    }
}
