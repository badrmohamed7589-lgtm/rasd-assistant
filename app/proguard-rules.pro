# قواعد R8 — مساعد الرصد الصوتي
# واجهة JNI: أسماء الدوال الخارجية يجب أن تبقى كما هي.
-keep class com.rasd.assistant.voice.WhisperEngine { native <methods>; }
-keepclasseswithmembernames class * { native <methods>; }

# Room: الكيانات وDAOs تُولّد وقت الترجمة؛ إبقاء أسماء الكيانات لسلامة المخطط.
-keep class com.rasd.assistant.data.*Entity { *; }
-dontwarn androidx.room.**
-dontwarn org.jetbrains.kotlinx.**
