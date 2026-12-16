import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val packEmuAbis =
    providers.gradleProperty("emuAbis").orElse("false").get().toBoolean()
val lernetVersion = providers.gradleProperty("lernetVersion").get()
val buildLabel = providers.gradleProperty("lernetBuildLabel").getOrElse(lernetVersion)

val signingStore = providers.gradleProperty("lernetSigningStore").orNull?.let(rootProject::file)
val signingPropertiesFile = signingStore?.resolveSibling("signing.properties") ?: rootProject.file(".release/signing.properties")
if (signingStore != null) {
    require(signingStore.isFile && signingPropertiesFile.isFile) {
        "The release keystore and its adjacent signing.properties must both exist"
    }
}
val signingProperties = Properties().apply {
    if (signingPropertiesFile.isFile) signingPropertiesFile.inputStream().use(::load)
}

android {
    namespace = "app.lernet"
    sourceSets.getByName("test").java.srcDir("../test-support/src/android/kotlin")
    sourceSets.getByName("androidTest").java.srcDir("../test-support/src/android/kotlin")
    sourceSets.getByName("androidTest").java.srcDir("../test-support/src/main/kotlin")
    sourceSets.getByName("test").java.srcDir("../test-support/src/layout/kotlin")
    sourceSets.getByName("test").java.srcDir("../test-support/src/test/kotlin")
    compileSdk = 36
    // Already compressed by page. AssetManager can seek to the selected page without inflating the entire snapshot.
    androidResources {
        noCompress += "hop-asn.idx"
    }

    defaultConfig {
        applicationId = "app.lernet"
        manifestPlaceholders["lernetAppLabel"] = "@string/app_name"
        minSdk = 26
        targetSdk = 36
        versionCode = 149
        versionName = buildLabel
        buildConfigField("String", "GIT_SHA", "\"${gitHeadSha()}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            // Phone ship stays arm64-v8a. Leadaxe AAR also ships real x86_64/x86
            // libbox.so; `-PemuAbis` packs those for the box x86_64 AVD only.
            abiFilters +=
                if (packEmuAbis) {
                    listOf("x86_64", "x86")
                } else {
                    listOf("arm64-v8a")
                }
        }
    }

    signingConfigs {
        if (signingPropertiesFile.isFile) {
            create("lernetRelease") {
                storeFile = signingStore ?: rootProject.file(signingProperties.getProperty("storeFile"))
                storePassword = signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = signingProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            val isolatedPreview = providers.gradleProperty("lernetIsolatedPreview").orNull == "true"
            val cassettePreview = isolatedPreview && providers.gradleProperty("lernetPreviewChannel").orNull == "cassette"
            val tapePreview = isolatedPreview && providers.gradleProperty("lernetPreviewChannel").orNull == "tape"
            val studioPreview = isolatedPreview && providers.gradleProperty("lernetPreviewChannel").orNull == "studio"
            // Studio is a standalone install that may hold real profiles. Keep its process
            // closed to debuggers even though it shares the local build's signing identity.
            if (studioPreview) isDebuggable = false
            if ((cassettePreview || tapePreview || studioPreview) && providers.gradleProperty("lernetUniversalPreview").orNull == "true") {
                ndk.abiFilters += listOf("arm64-v8a", "x86_64")
            }
            applicationIdSuffix = when {
                studioPreview -> ".preview.studio"
                tapePreview -> ".preview.tape"
                cassettePreview -> ".preview.cassette"
                isolatedPreview -> ".preview.network"
                else -> ".debug"
            }
            if (isolatedPreview) {
                manifestPlaceholders["lernetAppLabel"] = when {
                    studioPreview -> "LerNET Студия"
                    tapePreview -> "LerNET Лента"
                    cassettePreview -> "LerNET Кассеты"
                    else -> "LerNET Preview"
                }
            }
        }
        release {
            isMinifyEnabled = false
            if (signingPropertiesFile.isFile) signingConfig = signingConfigs.getByName("lernetRelease")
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

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
        disable += setOf("MissingTranslation", "GradleDependency")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

// Read HEAD through Gradle so a reused daemon also notices a new commit.
fun gitHeadSha(): String {
    val revision = runCatching {
        providers.exec {
            workingDir(rootProject.projectDir)
            commandLine("git", "rev-parse", "HEAD")
        }.standardOutput.asText.get().trim()
    }.getOrNull()
    if (revision == null || !revision.matches(Regex("[0-9a-fA-F]{40}"))) {
        logger.warn("Cannot determine the LerNET source revision for the engine log")
        return "unknown"
    }
    return revision.take(12)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core-ui"))
    implementation(project(":core-config"))
    implementation(project(":core-routing"))
    implementation(project(":core-engine"))
    implementation(files("../core-engine/libs/libbox.aar"))

    implementation(libs.androidx.core.ktx)
    // Audit N16: QR code from a picture, offline; plain Java, no Play services.
    implementation(libs.zxing.core)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.compose.infinite.canvas)
    implementation(libs.material.symbols.outlined)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.monitor)
    // Generate a fresh loopback-only certificate inside the disposable test process.
    androidTestImplementation(libs.bouncycastle.pkix)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.truth)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
