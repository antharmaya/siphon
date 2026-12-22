import java.net.URI
import java.security.MessageDigest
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
        versionCode = 602
        versionName = "0.6.2"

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

/**
 * The picture engine: gallery-dl (GPL-2.0, run as a program of its own) and the plain-Python parts it
 * needs, exactly as published. Each file is pinned by its SHA-256; none of it lives in this repo.
 */
abstract class FetchPictureEngine : DefaultTask() {
    @get:Input abstract val parts: ListProperty<String>
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction fun fetch() {
        val dir = out.get().dir("picture-engine").asFile.apply { deleteRecursively(); mkdirs() }
        parts.get().forEach { p ->
            val (name, sha, path) = p.split(" ")
            val bytes = URI("https://files.pythonhosted.org/packages/$path/$name").toURL().openStream().use { it.readBytes() }
            val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            check(got == sha) { "$name isn't the file that was pinned: $got" }
            dir.resolve(name).writeBytes(bytes)
        }
    }
}

val fetchPictureEngine = tasks.register<FetchPictureEngine>("fetchPictureEngine") {
    parts.set(
        listOf(
            "gallery_dl-1.32.22-py3-none-any.whl f174599733cb80aa579efc14304850de9b1704f217b220b52bbd34f9d5187655 9a/17/a923cb2070245a450d306b17918d5e6ba8d152c3edb7a2855d34cae9e5d3",
            "requests-2.34.2-py3-none-any.whl 2a0d60c172f83ac6ab31e4554906c0f3b3588d37b5cb939b1c061f4907e278e0 a0/f4/c67b0b3f1b9245e8d266f0f112c500d50e5b4e83cb6f3b71b6528104182a",
            "urllib3-2.8.1-py3-none-any.whl 12e17a1ecf5a4b92c85b50e43c624b039033bf0ffadb98f77cd8e53fa57b0435 2a/6c/4df62db7d535c9b55abf7dfc92f86f15234eb82f7f45ce9ffc2be9f70743",
            "idna-3.22-py3-none-any.whl 31a31af1332d71003834bba75d6ace36b5c68932a27e803d745d3fb0e78988e4 30/a7/caf58945e4b58d65a2e1600a58874c054186ed409c4ea39de423a0862dcb",
            "certifi-2026.11.20-py3-none-any.whl 7422df25243767b9877031a2248cb14d09ddac9beee846f4cef3d5c9191d488f 6d/39/5eec3296860b94ac20bb8ed807725b88f6adfab3f343df592afd975f5f86",
            "charset_normalizer-3.5.3-py3-none-any.whl 96e268b0cbda016ac519513294fcd17032264085b600abaac58b93049477e132 d2/0d/07ab8eb9b7015274353eac2add4067bde1ab1b51912bbae505392905eedd",
        ),
    )
}

/** The engines native/build.sh made: programs and libraries for the phone, and what they read. */
abstract class PlaceEngines : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val built: DirectoryProperty
    /** NOTICE and the licence texts, shown inside the app. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val legal: ConfigurableFileCollection
    @get:OutputDirectory abstract val libs: DirectoryProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction fun place() {
        val from = built.get().asFile
        check(from.resolve("arm64-v8a/libsiphonpy.so").isFile) { "No engines yet: run android/native/build.sh first" }
        from.resolve("arm64-v8a").copyRecursively(libs.get().dir("arm64-v8a").asFile, overwrite = true)
        val to = assets.get().dir("engines").asFile.apply { mkdirs() }
        listOf("python.zip", "yt-dlp", "certificates.pem").forEach { from.resolve(it).copyTo(to.resolve(it), overwrite = true) }
        val words = assets.get().dir("legal").asFile.apply { deleteRecursively(); mkdirs() }
        legal.files.forEach { it.copyTo(words.resolve(it.name), overwrite = true) }
    }
}
val placeEngines = tasks.register<PlaceEngines>("placeEngines") { built.set(layout.projectDirectory.dir("../native/out")); legal.from(layout.projectDirectory.file("../NOTICE"), fileTree("../licenses")) }
androidComponents.onVariants { v ->
    v.sources.assets?.addGeneratedSourceDirectory(fetchPictureEngine, FetchPictureEngine::out)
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
