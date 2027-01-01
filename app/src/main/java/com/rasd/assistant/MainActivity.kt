package com.rasd.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rasd.assistant.ui.RasdApp
import com.rasd.assistant.ui.RasdTheme
import com.rasd.assistant.ui.RasdViewModel

/**
 * نقطة الدخول: واجهة عربية RTL بالكامل وثيم Material3.
 * إذن RECORD_AUDIO لا يُطلب هنا؛ يُطلب عند أول استخدام للمايك فقط
 * (في شاشتي الأمر الصوتي والإملاء)، وعند الرفض البديل كيبورد كامل.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                RasdTheme {
                    val viewModel: RasdViewModel = viewModel()
                    RasdApp(viewModel)
                }
            }
        }
    }
}
