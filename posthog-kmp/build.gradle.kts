import com.vanniktech.maven.publish.KotlinMultiplatform
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar
import java.util.Properties

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.mavenPublish)
    // Builds the HTML that scripts/generate_markdown.py turns into references/. Not published.
    alias(libs.plugins.dokka)
}

val versionProperties = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val versionMajor = versionProperties["VERSION_MAJOR"] as String
val versionMinor = versionProperties["VERSION_MINOR"] as String
val versionPatch = versionProperties["VERSION_PATCH"] as String
group = providers.gradleProperty("GROUP").get()
version = "$versionMajor.$versionMinor.$versionPatch"

// Generate a common Kotlin source exposing the SDK version (single source of truth:
// version.properties) so platform implementations can report it to PostHog.
val generatedVersionDir = layout.buildDirectory.dir("generated/posthogVersion/kotlin")
val generatePostHogVersion = tasks.register("generatePostHogVersion") {
    val versionValue = version.toString()
    val outputDir = generatedVersionDir
    inputs.property("version", versionValue)
    outputs.dir(outputDir)
    doLast {
        val pkgDir = outputDir.get().dir("com/posthog/kmp").asFile
        pkgDir.mkdirs()
        pkgDir.resolve("PostHogKmpVersion.kt").writeText(
            """
            |package com.posthog.kmp
            |
            |/** Generated from version.properties; do not edit by hand. */
            |internal object PostHogKmpVersion {
            |    /** Current posthog-kmp SDK version (e.g. "$versionValue"). */
            |    const val VERSION: String = "$versionValue"
            |}
            |
            """.trimMargin()
        )
    }
}

kotlin {
    explicitApi()

    // Fails the build when the public API changes without an updated dump in posthog-kmp/api/.
    // After an intended change, run ./gradlew :posthog-kmp:updateKotlinAbi and commit the dump.
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()

    android {
        namespace = "com.posthog.kmp"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = 23

        withHostTestBuilder {}

        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    iosX64()
    iosArm64()
    iosSimulatorArm64()
    macosArm64()

    swiftPMDependencies {
        discoverClangModulesImplicitly = false
        iosMinimumDeploymentTarget.set("15.0")
        macosMinimumDeploymentTarget.set("12.0")
        // TODO(replay-network-headers-bodies): verify published version & Package.resolved before merge
        swiftPackage(
            url = url("https://github.com/PostHog/posthog-ios.git"),
            version = exact(libs.versions.posthog.ios.get()),
            products = listOf(product("PostHog")),
            importedClangModules = listOf("PostHog")
        )
    }

    js {
        browser {
            webpackTask {
                mainOutputFileName = "posthog-kmp.js"
            }
        }
        nodejs()
        binaries.library()
    }

    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        binaries.library()
    }

    jvm {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    sourceSets {
        val commonMain = getByName("commonMain") {
            kotlin.srcDir(generatedVersionDir)
        }

        val commonTest = getByName("commonTest") {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        // shared delegation to the core PostHogInterface for the two JVM-backed targets
        val jvmCommonMain = create("jvmCommonMain") {
            dependsOn(commonMain)
            dependencies {
                implementation(libs.posthog.core)
            }
        }

        getByName("androidMain") {
            dependsOn(jvmCommonMain)
            dependencies {
                implementation(libs.posthog.android)
                compileOnly(libs.okhttp)
            }
        }

        getByName("androidHostTest") {
            dependencies {
                implementation(libs.okhttp)
            }
        }

        val appleMain = create("appleMain") {
            dependsOn(commonMain)
        }
        val iosMain = create("iosMain") {
            dependsOn(appleMain)
        }
        getByName("macosArm64Main") { dependsOn(appleMain) }
        val appleTest = create("appleTest") {
            dependsOn(commonTest)
        }
        val iosTest = create("iosTest") {
            dependsOn(appleTest)
        }
        getByName("macosArm64Test") { dependsOn(appleTest) }

        getByName("iosX64Main") { dependsOn(iosMain) }
        getByName("iosX64Test") { dependsOn(iosTest) }
        getByName("iosArm64Main") { dependsOn(iosMain) }
        getByName("iosArm64Test") { dependsOn(iosTest) }
        getByName("iosSimulatorArm64Main") { dependsOn(iosMain) }
        getByName("iosSimulatorArm64Test") { dependsOn(iosTest) }

        getByName("jsMain") {
            dependencies {
                implementation(npm("posthog-js", libs.versions.posthog.js.get()))
            }
        }

        getByName("wasmJsMain") {
            dependencies {
                implementation(npm("posthog-js", libs.versions.posthog.js.get()))
            }
        }

        getByName("wasmJsTest") {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }

        getByName("jvmMain") {
            dependsOn(jvmCommonMain)
            dependencies {
                // Okio 3.6.0 can produce invalid bytecode when optimized by Compose Desktop's ProGuard.
                implementation(libs.okio.jvm)
            }
        }
    }
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)

    // Sign only when a key is configured (CI provides ORG_GRADLE_PROJECT_signingInMemoryKey),
    // so publishToMavenLocal works on dev machines without one.
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }

    configure(KotlinMultiplatform(
        javadocJar = JavadocJar.Empty(),
        sourcesJar = SourcesJar.Sources()
    ))

    pom {
        name.set(project.findProperty("POM_NAME") as String? ?: "PostHog KMP")
        description.set(project.findProperty("POM_DESCRIPTION") as String? ?: "Kotlin Multiplatform PostHog SDK")
        url.set(project.findProperty("POM_URL") as String? ?: "https://github.com/PostHog/posthog-kmp")
        inceptionYear.set("2025")

        licenses {
            license {
                name.set(project.findProperty("POM_LICENCE_NAME") as String? ?: "MIT License")
                url.set(project.findProperty("POM_LICENCE_URL") as String? ?: "https://opensource.org/licenses/MIT")
                distribution.set(project.findProperty("POM_LICENCE_DIST") as String? ?: "repo")
            }
        }

        organization {
            name.set("PostHog")
            url.set("https://posthog.com")
        }

        developers {
            developer {
                id.set(project.findProperty("POM_DEVELOPER_ID") as String? ?: "posthog")
                name.set(project.findProperty("POM_DEVELOPER_NAME") as String? ?: "PostHog")
                email.set(project.findProperty("POM_DEVELOPER_EMAIL") as String? ?: "engineering@posthog.com")
                url.set(project.findProperty("POM_DEVELOPER_URL") as String? ?: "https://posthog.com")
                organization.set("PostHog")
                organizationUrl.set("https://posthog.com")
            }
        }

        scm {
            url.set(project.findProperty("POM_SCM_URL") as String? ?: "https://github.com/PostHog/posthog-kmp")
            connection.set(project.findProperty("POM_SCM_CONNECTION") as String? ?: "scm:git:git://github.com/PostHog/posthog-kmp.git")
            developerConnection.set(project.findProperty("POM_SCM_DEV_CONNECTION") as String? ?: "scm:git:ssh://git@github.com/PostHog/posthog-kmp.git")
        }
    }
}

// Ensure the generated version source exists before any Kotlin compilation / source jar.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
    dependsOn(generatePostHogVersion)
}
tasks.matching { it.name.endsWith("sourcesJar", ignoreCase = true) }.configureEach {
    dependsOn(generatePostHogVersion)
}
