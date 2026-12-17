import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

val localProperties = Properties().apply {
    val propertiesFile = rootProject.file("local.properties")
    if (propertiesFile.exists()) {
        propertiesFile.inputStream().use { load(it) }
    }
}

fun appConfigValue(name: String): String =
    providers.gradleProperty(name).orElse(localProperties.getProperty(name) ?: "").get()

val defaultBackendProvider = appConfigValue("backendProvider").ifBlank { "DEMO" }

android {
    namespace = "com.wabi25.rentease"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.wabi25.rentease"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resValue(
            "string",
            "google_web_client_id",
            appConfigValue("googleWebClientId"),
        )
        resValue(
            "string",
            "apps_script_api_url",
            appConfigValue("appsScriptApiUrl"),
        )
        resValue(
            "string",
            "supabase_url",
            appConfigValue("supabaseUrl"),
        )
        resValue(
            "string",
            "supabase_anon_key",
            appConfigValue("supabaseAnonKey"),
        )
        resValue(
            "string",
            "backend_provider_default",
            defaultBackendProvider,
        )
        resValue(
            "string",
            "privacy_notice_version",
            appConfigValue("privacyNoticeVersion").ifBlank { "1" },
        )
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:domain"))
    implementation(project(":core:sync"))
    implementation(project(":feature:auth"))
    implementation(project(":feature:home"))
    implementation(project(":feature:property"))
    implementation(project(":feature:tenant"))
    implementation(project(":feature:billing"))
    implementation(project(":feature:invoices"))
    implementation(project(":feature:payments"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.work.runtime)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
