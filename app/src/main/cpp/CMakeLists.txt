# whisper_jni — ربط whisper.cpp كمكتبة خارجية.
#
# مصدر whisper.cpp (بالترتيب):
#   1. إن وُجد مجلد vendor/whisper.cpp بجانب هذا الملف (submodule أو نسخة ملتزمة)
#      يُستخدم مباشرة — هذا هو الخيار المفضل لإصدار نهائي قابل لإعادة البناء أوفلاين.
#   2. وإلا FetchContent يجلب وسمًا مثبّتًا من GitHub وقت البناء في CI.
#      ملحوظة صدق: الجلب يحتاج إنترنت على جهاز البناء (CI) فقط؛ التطبيق نفسه
#      لا يحتاج إنترنت وقت التشغيل ولا يملك إذن INTERNET.
#
# الوسم مثبّت عمدًا (لا main) حتى لا يتغير المحرك تحتنا بين بناءين.
# عند الترقية: غيّر الوسم، ابنِ في CI، واختبر على جهاز قبل الإصدار.

cmake_minimum_required(VERSION 3.22)
project(rasd_whisper_jni C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

# خيارات whisper.cpp/ggml قبل إدخاله: مكتبة ثابتة تُدمج في libwhisper_jni.so،
# بلا أمثلة/اختبارات/سيرفر، وبلا -march=native (بناء متقاطع لـarm64 من x86_64)،
# وبلا OpenMP حتى لا نحتاج شحن libomp مع التطبيق.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/vendor/whisper.cpp/CMakeLists.txt")
    message(STATUS "whisper.cpp: استخدام النسخة المحلية vendor/whisper.cpp")
    add_subdirectory(vendor/whisper.cpp whisper.cpp-build)
else()
    message(STATUS "whisper.cpp: جلب الوسم v1.7.4 عبر FetchContent (يحتاج إنترنت في CI)")
    include(FetchContent)
    FetchContent_Declare(
        whisper_cpp
        GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
        GIT_TAG v1.7.4
        GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(whisper_cpp)
endif()

add_library(whisper_jni SHARED whisper_jni.cpp)

target_compile_options(whisper_jni PRIVATE -O3 -Wall -Wextra -fvisibility=hidden)

find_library(log_lib log)
find_library(android_lib android)

target_link_libraries(whisper_jni
    PRIVATE
        whisper
        ${android_lib}
        ${log_lib}
)

# إخفاء رموز ggml/whisper الداخلية من المكتبة المصدّرة؛ واجهة JNI فقط ظاهرة
# (JNIEXPORT يفرض الظهور لرموزها رغم -fvisibility=hidden).
target_link_options(whisper_jni PRIVATE "-Wl,--exclude-libs,ALL")
