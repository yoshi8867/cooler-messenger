/*
 * Copyright (C) 2022 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.hilt.gradle)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

// 서명 열쇠: 저장소 밖 ~/.gradle/cooler/cooler-release.jks, 비밀번호는 ~/.gradle/gradle.properties (docs/SIGNING.md)
val coolerStore = File(gradle.gradleUserHomeDir, "cooler/cooler-release.jks")
val coolerStorePassword = providers.gradleProperty("coolerReleaseStorePassword").orNull
val coolerSigned = coolerStore.isFile && !coolerStorePassword.isNullOrBlank()
// 판 번호 = 커밋 수. 노트북 빌드든 GitHub 빌드든 나중 커밋이 더 크다(같은 커밋이면 같아서 서로 덮어 깔린다)
val coolerCode = providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }.standardOutput.asText.get().trim().toInt()

android {
    namespace = "com.yoshi0311.cooler"
    compileSdk = 36
    sourceSets["main"].assets.srcDir("../docs/prompts")   // 설정 화면의 「zip 구성 요령 복사」가 읽는다
    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")   // DB 이전 시험(MigrationTest)이 옛 판 모양을 읽는다

    defaultConfig {
        applicationId = "com.yoshi0311.cooler"
        minSdk = 26
        targetSdk = 36
        versionCode = coolerCode
        versionName = "1.$coolerCode"
        // 서명 인증서의 SHA-256 지문 — 앱 안 업데이트가 받은 APK 를 이것과 맞춰 본다(공개해도 되는 값)
        buildConfigField("String", "RELEASE_CERT", "\"" + providers.gradleProperty("coolerReleaseCert").getOrElse("") + "\"")
        // 폰(arm64)과 에뮬레이터(x86_64)만 넣는다(예전에 ONNX Runtime 이 ABI 마다 20MB 남짓이라 걸러 둔 것 — 뜻 검색은 이제 PC 가 한다)
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }

        testInstrumentationRunner = "com.yoshi0311.cooler.HiltTestRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    // 열쇠가 있는 PC(집 노트북·교무실 PC·GitHub Actions)는 디버그 빌드를 그 열쇠로 서명한다 — 어디서 만들든 폰의 앱을 덮어 깐다.
    // 열쇠가 없으면 저장소의 공개 debug.keystore 로 서명하고 이름에 .debug 를 붙여 따로 깔리게 한다(진짜 앱을 건드리지 못한다)
    signingConfigs {
        getByName("debug") {
            storeFile = if (coolerSigned) coolerStore else file("debug.keystore")
            storePassword = if (coolerSigned) coolerStorePassword else "android"
            keyAlias = if (coolerSigned) "cooler" else "androiddebugkey"
            keyPassword = if (coolerSigned) coolerStorePassword else "android"
        }
    }

    buildTypes {
        getByName("debug") {
            if (!coolerSigned) applicationIdSuffix = ".debug"
            // 올리는 판(GitHub Actions — CI=true)만 코드를 줄인다(R8): 쓰지 않는 코드·리소스를 걷어 APK 가 작아진다. 이름은 바꾸지 않아(proguard-rules.pro 의
            // -dontobfuscate) 오류 기록은 그대로 읽힌다. 내 PC 의 빌드는 줄이지 않는다(빠르게) — 줄인 판을 PC 에서 만들어 보려면 CI=true 로 돌린다
            if (System.getenv("CI") == "true") {
                isMinifyEnabled = true
                isShrinkResources = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            }
        }
        getByName("release") {
            // ponytail: 릴리스 변종은 쓰지 않는다 — 폰에 올리는 것은 늘 디버그 변종(run-as 로 들여다볼 수 있게). 서명 없는 APK 만 나온다
            signingConfig = null
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        aidl = false
        buildConfig = true
        shaders = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    // Core Android dependencies
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    // Hilt Dependency Injection
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // Hilt and instrumented tests.
    androidTestImplementation(libs.hilt.android.testing)
    kspAndroidTest(libs.hilt.android.compiler)
    // Hilt and Robolectric tests.
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.android.compiler)

    // Arch Components
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Compose
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    // Tooling
    debugImplementation(libs.androidx.compose.ui.tooling)
    // Instrumented tests
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Local tests: jUnit, coroutines, Android runner
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    // Instrumented tests: jUnit rules and runners

    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.room.testing)

    // Network (아직 쓰는 코드 없음)
    implementation(libs.okhttp)

    // 뜻으로 찾기: 임베딩 모델을 폰에서 돌린다(모델 파일은 APK 에 없다 — tools/rag_model.py)

    // Navigation
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}
