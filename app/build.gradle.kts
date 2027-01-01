import java.io.File
import org.gradle.api.GradleException

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

val releaseStorePath: String? = System.getenv("ANDROID_KEYSTORE_PATH")
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
val releaseStorePassword: String? = System.getenv("KEYSTORE_PASSWORD")
    ?.takeIf { it.isNotEmpty() }
val releaseKeyAlias: String? = System.getenv("KEY_ALIAS")
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
val releaseKeyPassword: String? = System.getenv("KEY_PASSWORD")
    ?.takeIf { it.isNotEmpty() }

val releaseStoreFile: File? = releaseStorePath?.let { path ->
    val candidate = File(path)
    if (candidate.isAbsolute) candidate else rootProject.file(path)
}?.takeIf { it.isFile }

val hasReleaseSigning: Boolean = releaseStoreFile != null &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

gradle.taskGraph.whenReady {
    val needsReleaseSigning = allTasks.any {
        it.name.equals("assembleRelease", ignoreCase = true) ||
            it.name.equals("bundleRelease", ignoreCase = true) ||
            it.name.equals("packageRelease", ignoreCase = true) ||
            it.name.equals("packageReleaseBundle", ignoreCase = true)
    }
    if (needsReleaseSigning && !hasReleaseSigning) {
        throw GradleException(
            "Release signing is not configured. Set ANDROID_KEYSTORE_PATH, " +
                "KEYSTORE_PASSWORD, KEY_ALIAS, and KEY_PASSWORD environment variables."
        )
    }
}

android {
    namespace = "com.batterytracker"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.batterytracker"
        minSdk = 26
        targetSdk = 34
        versionCode = 25
        versionName = "1.6.5"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val gdriveClientId = providers.gradleProperty("GDRIVE_CLIENT_ID").orElse("").get()
        val onedriveClientId = providers.gradleProperty("ONEDRIVE_CLIENT_ID").orElse("").get()
        buildConfigField("String", "GDRIVE_CLIENT_ID", "\"$gdriveClientId\"")
        buildConfigField("String", "ONEDRIVE_CLIENT_ID", "\"$onedriveClientId\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.navigation:navigation-fragment-ktx:2.7.6")
    implementation("androidx.navigation:navigation-ui-ktx:2.7.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")
    implementation("com.kizitonwose.calendar:view:2.5.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
}
