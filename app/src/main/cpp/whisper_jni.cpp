// whisper_jni.cpp — واجهة JNI بين Kotlin (WhisperEngine) وwhisper.cpp.
//
// العقد مع جانب Kotlin:
//   nativeInitFromFile(path, threads)            -> handle (0 عند الفشل يُرمى استثناء)
//   nativeInitFromFd(fd, offset, length, threads)-> handle؛ يأخذ ملكية الـfd
//   nativeTranscribe(handle, pcm, language, initialPrompt) -> String (نص عربي)
//   nativeRelease(handle)                        -> يحرر كل شيء؛ آمن مع 0
//
// الصوت المتوقع: PCM أحادي القناة 16kHz، عينات float في [-1, 1]، حتى 30 ثانية
// (نافذة الإملاء في التطبيق 6 ثوانٍ؛ السقف هنا حماية لا سياسة منتج).
//
// تقييد القاموس: whisper.cpp لا يدعم grammar/قاموسًا صارمًا. الـinitialPrompt
// يرجّح مفردات الأرقام المصرية احتماليًا فقط. التحقق الصارم (رقم ضمن النهاية
// العظمى / غائب / مرصود / امسح) مسؤولية مسار domain في Kotlin، ولا يجوز أن
// يصل أي نص خام من هنا إلى الكشف دون مروره بذلك التحقق.
//
// ملحوظة صدق: هذا الكود لم يُبنَ بNDK فعلي بعد (لا NDK محلي في بيئة التطوير)؛
// أول تجميع حقيقي سيكون في GitHub Actions. واجهات whisper.h المستخدمة هي
// واجهات الوسم المثبّت في CMakeLists.txt ‏(v1.7.4).

#include <jni.h>
#include <android/log.h>

#include <cerrno>
#include <cstring>
#include <mutex>
#include <string>

#include <sys/mman.h>
#include <unistd.h>

#include "whisper.h"

#define LOG_TAG "rasd_whisper_jni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// مقبض محرك واحد: سياق whisper + منطقة mmap اختيارية (عند التحميل من assets).
// الـmutex يجعل التحويل والتحرير آمنين من خيوط مختلفة؛ whisper_context نفسه
// ليس آمنًا للاستدعاء المتزامن.
struct EngineHandle {
    whisper_context* ctx = nullptr;
    void* map_addr = MAP_FAILED;
    size_t map_len = 0;
    int threads = 4;
    std::mutex mutex;
};

void throw_exception(JNIEnv* env, const char* class_name, const std::string& message) {
    jclass cls = env->FindClass(class_name);
    if (cls != nullptr) {
        env->ThrowNew(cls, message.c_str());
        env->DeleteLocalRef(cls);
    }
}

int clamp_threads(jint threads) {
    if (threads < 1) return 1;
    if (threads > 8) return 8;
    return threads;
}

whisper_context_params cpu_params() {
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;  // CPU فقط: أجهزة الهدف متنوعة وGPU/Vulkan غير مضمون.
    return params;
}

EngineHandle* make_handle(whisper_context* ctx, jint threads) {
    if (ctx == nullptr) return nullptr;
    auto* handle = new EngineHandle();
    handle->ctx = ctx;
    handle->threads = clamp_threads(threads);
    return handle;
}

std::string trim(const std::string& s) {
    const size_t begin = s.find_first_not_of(" \t\r\n");
    if (begin == std::string::npos) return "";
    const size_t end = s.find_last_not_of(" \t\r\n");
    return s.substr(begin, end - begin + 1);
}

}  // namespace

extern "C" {

// تحميل موديل من مسار ملف عادي (filesDir بعد نسخ الأصل، أو nativeLibraryDir
// عند شحن الموديل كـlib*.so غير مضغوط — انظر PLAN.md §3).
JNIEXPORT jlong JNICALL
Java_com_rasd_assistant_voice_WhisperEngine_nativeInitFromFile(
        JNIEnv* env, jobject /*thiz*/, jstring model_path, jint threads) {
    if (model_path == nullptr) {
        throw_exception(env, "java/lang/IllegalArgumentException", "مسار الموديل فارغ");
        return 0;
    }
    const char* path = env->GetStringUTFChars(model_path, nullptr);
    if (path == nullptr) return 0;  // OutOfMemoryError معلّقة من الـVM.

    whisper_context* ctx =
            whisper_init_from_file_with_params(path, cpu_params());
    env->ReleaseStringUTFChars(model_path, path);

    EngineHandle* handle = make_handle(ctx, threads);
    if (handle == nullptr) {
        throw_exception(env, "java/lang/IllegalStateException",
                        "فشل تحميل موديل whisper من ملف (مسار خاطئ أو ملف تالف؟)");
        return 0;
    }
    LOGI("حُمّل الموديل من ملف، خيوط=%d", handle->threads);
    return reinterpret_cast<jlong>(handle);
}

// تحميل موديل من واصف ملف (AssetFileDescriptor لأصل غير مضغوط في الـAPK):
// mmap للمنطقة [offset, offset+length) ثم تهيئة whisper من الذاكرة. تبقى
// منطقة الـmmap حيّة داخل المقبض حتى nativeRelease، فلا نفترض أن whisper
// نسخ كل شيء. ملكية الـfd تنتقل إلينا: يُغلق هنا دائمًا (نجاحًا أو فشلًا)
// لأن الـmmap يبقي الملف حيًّا بعد الإغلاق.
JNIEXPORT jlong JNICALL
Java_com_rasd_assistant_voice_WhisperEngine_nativeInitFromFd(
        JNIEnv* env, jobject /*thiz*/, jint fd, jlong offset, jlong length,
        jint threads) {
    if (fd < 0 || offset < 0 || length <= 0) {
        if (fd >= 0) close(fd);
        throw_exception(env, "java/lang/IllegalArgumentException",
                        "واصف/إزاحة/طول موديل غير صالح");
        return 0;
    }

    // mmap يتطلب إزاحة مضاعفة لحجم الصفحة؛ إزاحة الأصل داخل الـAPK قد لا تكون
    // كذلك، فنقرّب البداية لأسفل ونمرر المؤشر المزاح إلى whisper.
    const long page = sysconf(_SC_PAGESIZE);
    const off_t aligned_offset = static_cast<off_t>(offset) & ~(page - 1);
    const size_t delta = static_cast<size_t>(offset - aligned_offset);
    const size_t map_len = delta + static_cast<size_t>(length);

    void* map = mmap(nullptr, map_len, PROT_READ, MAP_PRIVATE, fd, aligned_offset);
    const int saved_errno = errno;
    close(fd);
    if (map == MAP_FAILED) {
        throw_exception(env, "java/lang/IllegalStateException",
                        std::string("فشل mmap للموديل: ") + std::strerror(saved_errno));
        return 0;
    }
    // تلميح للنواة: قراءة متسلسلة غالبًا عند تحميل الأوزان.
    madvise(map, map_len, MADV_SEQUENTIAL);

    auto* model_bytes = static_cast<char*>(map) + delta;
    whisper_context* ctx = whisper_init_from_buffer_with_params(
            model_bytes, static_cast<size_t>(length), cpu_params());

    EngineHandle* handle = make_handle(ctx, threads);
    if (handle == nullptr) {
        munmap(map, map_len);
        throw_exception(env, "java/lang/IllegalStateException",
                        "فشل تهيئة whisper من ذاكرة الأصل (أصل مضغوط أو تالف؟)");
        return 0;
    }
    handle->map_addr = map;
    handle->map_len = map_len;
    LOGI("حُمّل الموديل من أصل mmap ‏(%lld بايت)، خيوط=%d",
         static_cast<long long>(length), handle->threads);
    return reinterpret_cast<jlong>(handle);
}

// تحويل PCM ‏16kHz mono إلى نص. دالة حاجبة (blocking): تُستدعى من خيط خلفي
// في Kotlin، لا من خيط الواجهة أبدًا.
JNIEXPORT jstring JNICALL
Java_com_rasd_assistant_voice_WhisperEngine_nativeTranscribe(
        JNIEnv* env, jobject /*thiz*/, jlong handle_ptr, jfloatArray pcm,
        jstring language, jstring initial_prompt) {
    auto* handle = reinterpret_cast<EngineHandle*>(handle_ptr);
    if (handle == nullptr || handle->ctx == nullptr) {
        throw_exception(env, "java/lang/IllegalStateException",
                        "المحرك غير مهيأ أو حُرّر بالفعل");
        return nullptr;
    }
    if (pcm == nullptr) {
        throw_exception(env, "java/lang/IllegalArgumentException", "بيانات الصوت فارغة");
        return nullptr;
    }
    const jsize n_samples = env->GetArrayLength(pcm);
    constexpr jsize kMaxSamples = 16000 * 30;  // سقف حماية 30 ثانية.
    if (n_samples <= 0 || n_samples > kMaxSamples) {
        throw_exception(env, "java/lang/IllegalArgumentException",
                        "طول الصوت خارج النطاق المسموح (حتى 30 ثانية عند 16kHz)");
        return nullptr;
    }

    jfloat* samples = env->GetFloatArrayElements(pcm, nullptr);
    if (samples == nullptr) return nullptr;

    const char* lang = language != nullptr
            ? env->GetStringUTFChars(language, nullptr) : nullptr;
    const char* prompt = initial_prompt != nullptr
            ? env->GetStringUTFChars(initial_prompt, nullptr) : nullptr;

    whisper_full_params params =
            whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = handle->threads;
    params.language = (lang != nullptr && lang[0] != '\0') ? lang : "ar";
    params.translate = false;
    params.no_context = true;        // كل أمر مستقل؛ لا سياق من الطالب السابق.
    params.single_segment = true;    // أمر قصير واحد.
    params.max_tokens = 32;          // سقف ضد الهلوسة المطوّلة في أمر من كلمتين.
    params.temperature = 0.0f;       // greedy حتمي قدر الإمكان.
    params.suppress_blank = true;
    params.suppress_non_speech_tokens = true;
    params.token_timestamps = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.initial_prompt = prompt;  // ترجيح مفردات فقط — انظر رأس الملف.

    int rc;
    {
        std::lock_guard<std::mutex> lock(handle->mutex);
        rc = whisper_full(handle->ctx, params, samples, n_samples);
    }

    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    if (lang != nullptr) env->ReleaseStringUTFChars(language, lang);
    if (prompt != nullptr) env->ReleaseStringUTFChars(initial_prompt, prompt);

    if (rc != 0) {
        throw_exception(env, "java/lang/IllegalStateException",
                        "فشل whisper_full برمز " + std::to_string(rc));
        return nullptr;
    }

    std::string text;
    const int n_segments = whisper_full_n_segments(handle->ctx);
    for (int i = 0; i < n_segments; ++i) {
        const char* segment = whisper_full_get_segment_text(handle->ctx, i);
        if (segment == nullptr) continue;
        if (!text.empty()) text += ' ';
        text += segment;
    }
    return env->NewStringUTF(trim(text).c_str());
}

JNIEXPORT void JNICALL
Java_com_rasd_assistant_voice_WhisperEngine_nativeRelease(
        JNIEnv* /*env*/, jobject /*thiz*/, jlong handle_ptr) {
    auto* handle = reinterpret_cast<EngineHandle*>(handle_ptr);
    if (handle == nullptr) return;
    {
        std::lock_guard<std::mutex> lock(handle->mutex);
        if (handle->ctx != nullptr) {
            whisper_free(handle->ctx);
            handle->ctx = nullptr;
        }
        if (handle->map_addr != MAP_FAILED) {
            munmap(handle->map_addr, handle->map_len);
            handle->map_addr = MAP_FAILED;
            handle->map_len = 0;
        }
    }
    delete handle;
    LOGI("حُرّر محرك whisper");
}

}  // extern "C"
