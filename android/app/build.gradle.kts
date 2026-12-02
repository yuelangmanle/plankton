import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val releaseSigningProperties = Properties().apply {
    val file = rootProject.file("../.secrets/release-signing/release-signing.properties")
    if (file.isFile) file.inputStream().use(::load)
}
val releaseSigningDirectory = rootProject.file("../.secrets/release-signing")
val releaseKeyStore = releaseSigningDirectory.resolve("plankton-release.jks")

android {
    namespace = "com.plankton.one102"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.plankton.one102"
        minSdk = 34
        targetSdk = 35
        versionCode = 850
        versionName = "8.5"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            if (releaseKeyStore.isFile) storeFile = releaseKeyStore
            releaseSigningProperties.getProperty("storePassword")?.let { storePassword = it }
            releaseSigningProperties.getProperty("keyAlias")?.let { keyAlias = it }
            releaseSigningProperties.getProperty("keyPassword")?.let { keyPassword = it }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // 独立测试版：使用不同 applicationIdSuffix（com.plankton.one102.test）与独立应用名，
        // 可与手机上已安装的正式版并存，无需 release 密钥且不会覆盖旧数据。
        create("beta") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".test"
            versionNameSuffix = "-test"
            resValue("string", "app_name", "浮游动物一体化(测试)")
            matchingFallbacks += listOf("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.15"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.9")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.google.android.material:material:1.12.0")

    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation(project(":core-calc"))
    implementation(project(":core-export"))

    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
}

// Keep historical debug APKs per version (see docs/当前程序情况.md iteration rules).
afterEvaluate {
    val vName = android.defaultConfig.versionName ?: "0.0.0"
    val vCode = android.defaultConfig.versionCode
    // Gradle root is `android/`; archive to repo root `apk_history/`.
    val archiveDir = rootProject.layout.projectDirectory.dir("../apk_history/debug")

    val archiveTask = tasks.register<Copy>("archiveDebugApk") {
        dependsOn("assembleDebug")
        from(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
        into(archiveDir)
        rename { "app-debug-v${vName}(${vCode}).apk" }
    }

    tasks.named("assembleDebug").configure { finalizedBy(archiveTask) }

    val betaArchiveDir = rootProject.layout.projectDirectory.dir("../apk_history/beta")
    val archiveBetaTask = tasks.register<Copy>("archiveBetaApk") {
        dependsOn("assembleBeta")
        from(layout.buildDirectory.file("outputs/apk/beta/app-beta.apk"))
        into(betaArchiveDir)
        rename { "app-beta-v${vName}(${vCode})-test.apk" }
    }

    tasks.named("assembleBeta").configure { finalizedBy(archiveBetaTask) }
}
