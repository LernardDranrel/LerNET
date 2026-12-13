plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("org.jetbrains.compose") version "1.10.3"
}

val lernetVersion = providers.gradleProperty("lernetVersion").get()
val buildLabel = providers.gradleProperty("lernetBuildLabel").getOrElse(lernetVersion)

tasks.processResources {
    inputs.property("lernetVersion", buildLabel)
    filesMatching("lernet-version.txt") {
        expand("lernetVersion" to buildLabel)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    // Keep the Android and desktop lever identical without importing the Android UI module.
    sourceSets.main {
        kotlin.srcDir("../core-ui/src/main/java/app/lernet/ui/controls")
    }
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

sourceSets.main {
    resources.srcDir("../core-engine/src/main/assets")
    resources.srcDir("../core-ui/src/main/assets")
}

tasks.withType<Test>().configureEach {
    // Native integration tests must run in an isolated Windows guest, never as an implicit unit-test side effect.
    systemProperty("lernet.nativeIntegration", providers.gradleProperty("lernetNativeIntegration").orNull == "true")
    // Release native Skia and window resources between test classes on the Windows runner.
    if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") forkEvery = 1
}

dependencies {
    implementation(project(":core-config-shared"))
    implementation(project(":core-engine-shared"))
    implementation(project(":core-routing"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation("net.java.dev.jna:jna:5.6.0")
    implementation("net.java.dev.jna:jna-platform:5.6.0")
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.truth)
}

compose.desktop {
    application {
        mainClass = "app.lernet.desktop.MainKt"
        if (providers.gradleProperty("lernetIsolatedPreview").orNull == "true") {
            jvmArgs += "-Dlernet.preview=true"
            val channel = providers.gradleProperty("lernetPreviewChannel").orNull
            if (channel in setOf("cassette", "tape", "studio")) jvmArgs += "-Dlernet.preview.channel=$channel"
        }
        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
            )
            packageName = "LerNET"
            packageVersion = lernetVersion
            // Desktop features use JDK services that jdeps can miss through reflection.
            includeAllModules = true
            windows {
                console = providers.gradleProperty("lernet.debugLauncher").orNull == "true"
                iconFile.set(project.file("src/main/resources/lernet.ico"))
                menu = true
                menuGroup = "LerNET"
                shortcut = true
            }
        }
    }
}
