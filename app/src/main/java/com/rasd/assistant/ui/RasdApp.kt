package com.rasd.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * جذر الواجهة: تنقّل بسيط بحالة (sealed Screen) بلا مكتبة navigation،
 * وشريط علوي بزر رجوع، وSnackbar تراجع ٣٠ ثانية بعد كل حفظ.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RasdApp(viewModel: RasdViewModel) {
    val state by viewModel.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    // تراجع ٣٠ ثانية: Snackbar مفتوح بمهلة صريحة (Long الافتراضية أقصر).
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event is UiEvent.ShowUndo) {
                launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = withTimeoutOrNull(30_000L) {
                        snackbarHostState.showSnackbar(
                            message = event.message,
                            actionLabel = "تراجع",
                            duration = SnackbarDuration.Indefinite
                        )
                    }
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.undoLast()
                    } else {
                        snackbarHostState.currentSnackbarData?.dismiss()
                    }
                }
            }
        }
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Long)
        viewModel.clearMessage()
    }

    BackHandler(enabled = state.screen != Screen.Home) {
        viewModel.navigate(Screen.Home)
    }

    val title = when (val screen = state.screen) {
        Screen.Home -> "مساعد الرصد الصوتي"
        is Screen.Voice -> when (screen.mode) {
            VoiceMode.RECORD -> "تسجيل درجة"
            VoiceMode.RETRIEVE -> "استرجاع درجة"
            VoiceMode.AVERAGE -> "متوسط طالب"
            VoiceMode.GENERAL -> "أمر صوتي"
        }
        Screen.Students -> "قائمة الطلاب"
        Screen.GradesGrid -> "جدول الدرجات"
        Screen.Dictation -> "إملاء المتوسطات"
        Screen.Trash -> "سلة المحذوفات"
        Screen.EditLog -> "سجل التعديلات"
        Screen.Settings -> "الإعدادات"
        Screen.Export -> "تصدير وتقارير"
        Screen.Import -> "استيراد من ملف"
        Screen.PhotoNames -> "أسماء من صورة سجل"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    if (state.screen != Screen.Home) {
                        TextButton(onClick = { viewModel.navigate(Screen.Home) }) {
                            Text("رجوع", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (state.loading && state.classes.isEmpty()) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else {
                AnimatedContent(
                    targetState = state.screen,
                    transitionSpec = {
                        (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 6 })
                            .togetherWith(
                                fadeOut(tween(160)) +
                                    slideOutHorizontally(tween(160)) { -it / 6 }
                            )
                    },
                    label = "screen-transition"
                ) { screen ->
                when (screen) {
                    Screen.Home -> HomeScreen(state, viewModel)
                    is Screen.Voice -> VoiceCommandScreen(state, viewModel, screen.mode)
                    Screen.Students -> StudentsScreen(state, viewModel)
                    Screen.GradesGrid -> GradesGridScreen(state, viewModel)
                    Screen.Dictation -> DictationScreen(state, viewModel)
                    Screen.Trash -> TrashScreen(state, viewModel)
                    Screen.EditLog -> EditLogScreen(state, viewModel)
                    Screen.Settings -> SettingsScreen(state, viewModel)
                    Screen.Export -> ExportScreen(state, viewModel)
                    Screen.Import -> ImportScreen(state, viewModel)
                    Screen.PhotoNames -> PhotoNamesScreen(state, viewModel)
                }
                }
            }
        }
    }
}
