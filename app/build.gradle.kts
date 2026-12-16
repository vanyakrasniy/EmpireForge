plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.redmod.loader"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.redmod.loader"
        minSdk = 24
        targetSdk = 34
        versionCode = 5
        versionName = "1.1.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // AAPT по умолчанию выкидывает каталоги, начинающиеся с "_" (например _framework
    // из Blazor WASM). Убираем шаблон <dir>_* из стандартного списка.
    androidResources {
        //
        // Файлы игры (assets/refs, assets/textures) в APK не кладём: их нельзя
        // распространять, приложение берёт их на телефоне из FusionCore и из игры.
        // Для своей сборки с ними: gradlew assembleDebug -PwithGameFiles
        val gameFiles = if (project.hasProperty("withGameFiles")) "" else ":!refs:!textures"
        ignoreAssetsPattern =
            "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~$gameFiles"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}

// Имя APK: EmpireForge-<версия>.apk вместо app-debug.apk
android.applicationVariants.all {
    outputs.all {
        (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
            "EmpireForge-${versionName}.apk"
    }
}

// Проверка разбора data.unity3d на ПК: gradlew testDebugUnitTest -PunityData=<путь> -PunityOut=<папка>
tasks.withType<Test>().configureEach {
    project.findProperty("unityData")?.let { systemProperty("unityData", it) }
    project.findProperty("unityOut")?.let { systemProperty("unityOut", it) }
    maxHeapSize = "2g"
}
