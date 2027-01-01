import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// توقيع الإصدار: من متغيرات البيئة التي يجهّزها CI (secrets أو مفتاح مولّد)،
// أو من keystore.properties محلي (غير ملتزم به في Git). بلا أي منهما يبقى
// بناء release غير موقّع ويوقّعه CI بـapksigner كما في build.yml.
val keystorePath: String? = System.getenv("RASD_KEYSTORE_PATH")
    ?: rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
        Properties().apply { file.inputStream().use { load(it) } }
            .getProperty("storeFile")
    }
fun signingProp(envName: String, propName: String): String? =
    System.getenv(envName) ?: rootProject.file("keystore.properties")
        .takeIf { it.exists() }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }
                .getProperty(propName)
        }

android {
    namespace = "com.rasd.assistant"
    compileSdk = 35
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.rasd.assistant"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // arm64 للهواتف + x86_64 لمحاكي CI واختبار الصوت؛ 32-bit خارج الدعم.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += "-DANDROID_STL=c++_static"
            }
        }
    }

    flavorDimensions += "model"
    productFlavors {
        create("egy") {
            dimension = "model"
            // الموديل المصري المضبوط: assets/models/small_egy_acft_q5_0.bin
            buildConfigField("String", "MODEL_ASSET", "\"models/small_egy_acft_q5_0.bin\"")
            buildConfigField("String", "MODEL_FLAVOR", "\"egy\"")
        }
        create("lite") {
            dimension = "model"
            applicationIdSuffix = ".lite"
            versionNameSuffix = "-lite"
            buildConfigField("String", "MODEL_ASSET", "\"models/ggml-base-q5_1.bin\"")
            buildConfigField("String", "MODEL_FLAVOR", "\"lite\"")
        }
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = signingProp("RASD_KEYSTORE_PASSWORD", "storePassword")
                keyAlias = signingProp("RASD_KEY_ALIAS", "keyAlias") ?: "rasd"
                keyPassword = signingProp("RASD_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (keystorePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // الموديل .bin غير مضغوط ليُفتح بـopenFd ويُمرَّر إلى JNI بـmmap بلا نسخ.
    androidResources {
        noCompress += "bin"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*"
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // OCR عربي أوفلاين للأسماء المطبوعة (بيانات ara.traineddata داخل APK).
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
