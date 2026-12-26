import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release signing key: never in the repo. Default location ~/.config/siphon-release/keystore.properties
// (storeFile, storePassword, keyAlias, keyPassword); override with SIPHON_RELEASE_KEYSTORE_PROPS.
// Without it, release packaging fails instead of quietly signing with the debug key.
val releaseKeyProps = Properties().apply {
    val path = System.getenv("SIPHON_RELEASE_KEYSTORE_PROPS")
        ?: "${System.getProperty("user.home")}/.config/siphon-release/keystore.properties"
    val f = file(path)
    if (f.isFile) f.inputStream().use { load(it) }
}
val hasReleaseKey = releaseKeyProps.getProperty("storeFile") != null

android {
    namespace = "com.antharmaya.siphon"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.antharmaya.siphon"
        minSdk = 26
        targetSdk = 36
        versionCode = 1004
        versionName = "0.10.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // One APK per CPU type (~a third of the size each) plus a universal one for anyone unsure.
    splits {
        abi {
            isEnable = true
            reset()
            // Python for Android comes for 64-bit phones only; every phone sold in years is one.
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseKeyProps.getProperty("storeFile"))
                storePassword = releaseKeyProps.getProperty("storePassword")
                keyAlias = releaseKeyProps.getProperty("keyAlias")
                keyPassword = releaseKeyProps.getProperty("keyPassword")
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
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true // between the app and its torrent process
    }

    // ScreenshotTest draws the real screens on the JVM (Robolectric), no phone or emulator needed.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                it.systemProperty("roborazzi.test.record", "true")
                it.maxHeapSize = "1536m"
                // -Ptongue=fa-IR runs every test as on a phone in that language: numbers and dates must survive it.
                (project.findProperty("tongue") as String?)?.split("-")?.let { t ->
                    it.systemProperty("user.language", t[0]); it.systemProperty("user.country", t.getOrElse(1) { "" })
                }
            }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    jvmToolchain(17)
}

/** The engines native/build.sh made: programs and libraries for the phone, and what they read. */
abstract class PlaceEngines : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val built: DirectoryProperty
    /** NOTICE and the licence texts, shown inside the app. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val legal: ConfigurableFileCollection
    /** What the desktop's engine and the phone's share, word for word. */
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val measure: RegularFileProperty
    @get:OutputDirectory abstract val libs: DirectoryProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction fun place() {
        val from = built.get().asFile
        check(from.resolve("arm64-v8a/libsiphonpy.so").isFile) { "No engines yet: run android/native/build.sh first" }
        from.resolve("arm64-v8a").copyRecursively(libs.get().dir("arm64-v8a").asFile, overwrite = true)
        val to = assets.get().dir("engines").asFile.apply { mkdirs() }
        listOf("python.zip", "yt-dlp", "certificates.pem").forEach { from.resolve(it).copyTo(to.resolve(it), overwrite = true) }
        measure.get().asFile.copyTo(to.resolve("siphon_measure.py"), overwrite = true)
        val words = assets.get().dir("legal").asFile.apply { deleteRecursively(); mkdirs() }
        legal.files.forEach { it.copyTo(words.resolve(it.name), overwrite = true) }
    }
}
val placeEngines = tasks.register<PlaceEngines>("placeEngines") { built.set(layout.projectDirectory.dir("../native/out")); measure.set(layout.projectDirectory.file("../../src/siphon/measure.py")); legal.from(layout.projectDirectory.file("../NOTICE"), fileTree("../licenses")) }
androidComponents.onVariants { v ->
    v.sources.assets?.addGeneratedSourceDirectory(placeEngines, PlaceEngines::assets)
    v.sources.jniLibs?.addGeneratedSourceDirectory(placeEngines, PlaceEngines::libs)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.squareup.okhttp3:okhttp-sse:5.5.1")

    // Pictures (Apache-2.0) and the player (Apache-2.0).
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("io.coil-kt.coil3:coil-video:3.7.0")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-session:1.11.2")
    // Keeping a part of a film: cut where the film allows it without encoding again (Apache-2.0, as the player).
    implementation("androidx.media3:media3-transformer:1.11.2")

    // The browser: scripts from a page's first moment, and requests its workers make (Apache-2.0).
    implementation("androidx.webkit:webkit:1.18.0")

    // Torrents: libtorrent (BSD-3-Clause) through libtorrent4j (MIT).
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")
    testRuntimeOnly("org.libtorrent4j:libtorrent4j-linux:2.1.0-39")


    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.82.0")
    // The screen tour on a real phone (scripts/phone_tour.sh).
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

tasks.matching { it.name.startsWith("package") && it.name.endsWith("Release") }.configureEach {
    val keyPresent = hasReleaseKey
    doFirst {
        if (!keyPresent) {
            throw GradleException(
                "No release signing key. Put keystore.properties in ~/.config/siphon-release/ " +
                    "or set SIPHON_RELEASE_KEYSTORE_PROPS. Release builds are never signed with the debug key."
            )
        }
    }
}
