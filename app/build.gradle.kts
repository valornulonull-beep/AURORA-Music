import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.aurora.music"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aurora.music"
        // wreq 0.12.3 provides Android ABI3 wheels for ARM64 and x86_64.
        // Chaquopy 17.2 supports Python 3.14 and stable-ABI wheels.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        minSdk = 26
        targetSdk = 35
        versionCode = 17
        versionName = "0.6.7-beta"
        vectorDrawables { useSupportLibrary = true }
    }

    signingConfigs {
        create("aurora") {
            if (keystoreProps.isNotEmpty()) {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            if (keystoreProps.isNotEmpty()) signingConfig = signingConfigs.getByName("aurora")
        }
        release {
            if (keystoreProps.isNotEmpty()) signingConfig = signingConfigs.getByName("aurora")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

// Prepare the Android wheels before Chaquopy resolves its requirements.
val prepareWreqWheels = tasks.register<Exec>("prepareWreqWheels") {
    val script = rootProject.file("tools/prepare_wreq.py")
    val output = layout.projectDirectory.dir("chaquopy-wheels").asFile
    inputs.file(script)
    outputs.files(
        output.resolve("wreq-0.12.3+aurora1-cp314-abi3-android_24_arm64_v8a.whl"),
        output.resolve("wreq-0.12.3+aurora1-cp314-abi3-android_24_x86_64.whl")
    )
    val python = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "python" else "python3"
    commandLine(python, script.absolutePath, output.absolutePath)
}

tasks.configureEach {
    // Chaquopy may generate requirements metadata before installation.
    // Prepare ABI wheels before either task so pip always sees the local wheels.
    if ((name.startsWith("generate") || name.startsWith("install")) &&
        name.endsWith("PythonRequirements")) {
        dependsOn(prepareWreqWheels)
    }
}

// SpotAPI 2 lê apenas metadados públicos; YTMusicAPI localiza correspondências.
// O áudio, quando autorizado e filtrado, é tratado pelo motor yt-dlp do Android.
chaquopy {
    defaultConfig {
        version = "3.14"
        // Chaquopy 17.2 requires the build Python major/minor to match the app runtime.
        buildPython("python3.14")
        pip {
            // Instalação explícita para manter o conjunto Android previsível.
            // O wheel wreq ABI3 é baixado e validado pelo notebook Colab.
            options("--no-deps")
            options("--find-links", "$projectDir/chaquopy-wheels")
            install("wreq==0.12.3+aurora1")
            install("spotapi==2.1.3")
            install("ytmusicapi==1.12.4")
            install("mutagen==1.48.1")
            install("requests==2.32.3")
            // requests' runtime dependencies are explicit because pip uses --no-deps.
            install("certifi==2026.10.19")
            install("charset-normalizer==3.4.4")
            install("idna==3.10")
            install("urllib3==2.5.0")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.01.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")

    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
