import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signierschlüssel liegt außerhalb des Repos, siehe README.
val keystore = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "de.stretch.einkaufsliste"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.stretch.ketokochen"
        minSdk = 26
        targetSdk = 36
        versionCode = 23
        versionName = "1.15.4"
        // Zum Testen im Emulator: -Pabi=x86_64
        ndk { abiFilters += (findProperty("abi") as String?)?.split(',') ?: listOf("arm64-v8a", "armeabi-v7a") }
    }
    // Es gibt nur diese eine Fassung. F-Droid baut sie unter diesem Namen.
    flavorDimensions += "fassung"
    productFlavors { create("keto") }
    // Die Liste ist mit einem Schlüssel von Google verschlüsselt; F-Droid lehnt sie ab.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    packaging {
        // Die Texterkennung liegt gepackt im APK, das spart gut die Hälfte.
        jniLibs.useLegacyPackaging = true
        // Tabellen für Verschlüsselungen, die in PDFs nicht vorkommen
        resources.excludes += "org/bouncycastle/pqc/**"
    }
    signingConfigs {
        if (!keystore.isEmpty) create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
}
// Die App gibt es nur für 64 Bit, das spart 6 MB.
androidComponents {
    onVariants(selector().withFlavor("fassung" to "keto")) { it.packaging.jniLibs.excludes.add("lib/armeabi-v7a/**") }
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Neuere Fassungen sind doppelt so groß und melden Nutzungsdaten an den Hersteller.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")

    testImplementation(testFixtures(project(":core")))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // Rechnet die Texterkennung auf dem PC, die Fassung für Android läuft dort nicht.
    testRuntimeOnly("com.microsoft.onnxruntime:onnxruntime:1.22.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
