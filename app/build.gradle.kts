import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

// Datos de firma: se leen de local.properties o de variables de entorno, nunca del repositorio.
//   VORTEX_STORE_FILE=vortex-release.jks
//   VORTEX_STORE_PASSWORD=...
//   VORTEX_KEY_ALIAS=vortex
//   VORTEX_KEY_PASSWORD=...
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secret(name: String): String? = (localProps.getProperty(name) ?: System.getenv(name))?.takeIf { it.isNotBlank() }
val releaseStore = secret("VORTEX_STORE_FILE")?.let { file(it) }?.takeIf { it.exists() }

// Firebase: si colocas tu archivo google-services.json en /app, el plugin se aplica automáticamente.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.vortex.erp"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vortex.erp"
        minSdk = 24
        targetSdk = 34
        versionCode = 3
        versionName = "1.1.1"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (releaseStore != null) create("release") {
            storeFile = releaseStore
            storePassword = secret("VORTEX_STORE_PASSWORD")
            keyAlias = secret("VORTEX_KEY_ALIAS") ?: "vortex"
            keyPassword = secret("VORTEX_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    buildFeatures {
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Interfaz: HTML5 + CSS3 + JavaScript en src/main/assets/www, mostrada con WebView
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.1")

    // Ciclo de vida y corrutinas (asincronía del puente JavaScript ↔ Kotlin)
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Room (almacenamiento local offline-first)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Retrofit (API de IA en Python/Flask)
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")

    // Firebase
    implementation(platform("com.google.firebase:firebase-bom:33.1.2"))
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-auth")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
