plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("org.jetbrains.compose") version "1.10.3"
}

val lernetVersion = providers.gradleProperty("lernetVersion").get()
val buildLabel = providers.gradleProperty("lernetBuildLabel").getOrElse(lernetVersion)
val isolatedPreview = providers.gradleProperty("lernetIsolatedPreview").orNull == "true"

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
    sourceSets.test {
        kotlin.srcDir("../test-support/src/main/kotlin")
        kotlin.srcDir("../test-support/src/layout/kotlin")
        kotlin.srcDir("../test-support/src/test/kotlin")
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
    implementation(libs.desktop.material3)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation("net.java.dev.jna:jna:5.6.0")
    implementation("net.java.dev.jna:jna-platform:5.6.0")
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    testImplementation(libs.bouncycastle.pkix)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.truth)
}

// Tests against the ZIP must use its application classes and Compose runtime.
// Only libraries absent from the application can be added to the test runner.
tasks.register("studioTestLibraries") {
    group = "verification"
    description = "List the test-only libraries for the isolated Studio ZIP review."
    dependsOn(tasks.testClasses)
    val extras = configurations.getByName("testRuntimeClasspath") - configurations.getByName("runtimeClasspath")
    val output = layout.buildDirectory.file("studio/test-libraries.txt")
    inputs.files(extras)
    outputs.file(output)
    doLast {
        val jars = extras.files.filter { it.extension == "jar" }.sortedBy { it.name }
        check(jars.isNotEmpty() && jars.all { it.isFile })
        val target = output.get().asFile
        target.parentFile.mkdirs()
        target.writeText(jars.joinToString("\n") { it.absolutePath })
    }
}

compose.desktop {
    application {
        mainClass = "app.lernet.desktop.MainKt"
        if (isolatedPreview) {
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
            // jpackage accepts the numeric part. The UI and instance identifier retain the channel suffix.
            packageVersion = if (isolatedPreview) {
                buildLabel.substringBefore('-').takeIf {
                    it.matches(Regex("""\d+\.\d+\.\d+"""))
                } ?: lernetVersion
            } else {
                lernetVersion
            }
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
