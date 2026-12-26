import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.asterfall.accountbook"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.asterfall.accountbook"
        minSdk = 31
        targetSdk = 36
        versionCode = 15
        versionName = "1.4.5"
        testInstrumentationRunner = "com.asterfall.accountbook.LedgerTestRunner"
    }

    val signingFile = rootProject.file("keystore.properties")
    if (signingFile.isFile) {
        val local = Properties().apply { signingFile.inputStream().use { load(it) } }
        val fields = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
        if (fields.all { !local.getProperty(it).isNullOrBlank() }) {
            val keyStore = rootProject.file(local.getProperty("storeFile"))
            if (keyStore.isFile) {
                signingConfigs.create("release") {
                    storeFile = keyStore
                    storePassword = local.getProperty("storePassword")
                    keyAlias = local.getProperty("keyAlias")
                    keyPassword = local.getProperty("keyPassword")
                }
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("staging") {
            initWith(getByName("release"))
            applicationIdSuffix = ".staging"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

composeCompiler {
    // 离线构建不生成额外的 Compose 分组映射；保留 R8 标准混淆映射。
    includeComposeMappingFile.set(false)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":data"))
    implementation(libs.core.ktx)
    implementation(libs.work.runtime)
    implementation(libs.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.preview)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.navigation.compose)
    implementation(libs.paging.common)
    implementation(libs.paging.compose)
    implementation(libs.coroutines.android)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.compose)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test.junit4)
    debugImplementation(libs.compose.tooling)
    debugImplementation(libs.compose.test.manifest)
}
