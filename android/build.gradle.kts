import com.android.build.api.dsl.LibraryExtension
import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.MavenPublishBaseExtension
import com.vanniktech.maven.publish.SourcesJar
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import kotlinx.validation.KotlinApiBuildTask
import kotlinx.validation.KotlinApiCompareTask

buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        // AGP 9 built-in Kotlin only guarantees an older KGP; pin ours.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.maven.publish) apply false
    alias(libs.plugins.binary.compatibility.validator)
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}

val libraryProjects = listOf(":bugeye-api", ":bugeye", ":bugeye-okhttp")

// Shared setup for every published Bugeye library.
configure(libraryProjects.map { project(it) }) {
    val catalog = rootProject.extensions.getByType<VersionCatalogsExtension>().named("libs")
    fun versionOf(name: String): String = catalog.findVersion(name).get().requiredVersion

    pluginManager.apply("com.vanniktech.maven.publish")

    pluginManager.withPlugin("com.android.library") {
        extensions.configure<LibraryExtension> {
            compileSdk = versionOf("compileSdk").toInt()

            defaultConfig {
                minSdk = versionOf("minSdk").toInt()
                lint.targetSdk = versionOf("targetSdk").toInt()
                aarMetadata.minCompileSdk = versionOf("consumerCompileSdk").toInt()
            }

            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_11
                targetCompatibility = JavaVersion.VERSION_11
            }

            lint {
                warningsAsErrors = true
                abortOnError = true
                // Version-bump advice is not a build failure; dependency versions are chosen on purpose.
                disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
            }
        }

        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        extensions.configure<KotlinAndroidProjectExtension> {
            explicitApi()
            coreLibrariesVersion = "2.2.0"
            compilerOptions {
                languageVersion.set(KotlinVersion.KOTLIN_2_2)
                apiVersion.set(KotlinVersion.KOTLIN_2_2)
                jvmTarget.set(JvmTarget.JVM_11)
                freeCompilerArgs.add("-opt-in=dev.bugeye.BugeyeInternalApi")
            }
        }

        // The Kotlin plugin ids the validator keys on are absent under AGP's built-in Kotlin, and the
        // Kotlin Gradle plugin's own ABI validation does not see Android classes, so the validator's
        // tasks are wired to the release compilation by hand.
        if (project.path != ":bugeye") afterEvaluate {
            val abiTool = configurations.create("abiTool") {
                isCanBeConsumed = false
                isCanBeResolved = true
            }
            dependencies.add(abiTool.name, "org.ow2.asm:asm:9.6")
            dependencies.add(abiTool.name, "org.ow2.asm:asm-tree:9.6")
            dependencies.add(abiTool.name, "org.jetbrains.kotlin:kotlin-metadata-jvm:${versionOf("kotlin")}")

            val compileRelease = tasks.named<KotlinCompile>("compileReleaseKotlin")
            val apiBuild = tasks.register<KotlinApiBuildTask>("apiBuild") {
                runtimeClasspath.from(abiTool)
                inputClassesDirs.from(compileRelease.flatMap { it.destinationDirectory })
                inputDependencies.from(compileRelease.map { it.libraries })
                outputApiFile.set(layout.buildDirectory.file("api/${project.name}.api"))
                nonPublicMarkers.add("dev.bugeye.BugeyeInternalApi")
            }
            val apiCheck = tasks.register<KotlinApiCompareTask>("apiCheck") {
                projectApiFile.set(layout.projectDirectory.file("api/${project.name}.api"))
                generatedApiFile.set(apiBuild.flatMap { it.outputApiFile })
            }
            tasks.register<Copy>("apiDump") {
                from(apiBuild.flatMap { it.outputApiFile })
                into(layout.projectDirectory.dir("api"))
            }
            tasks.named("check") { dependsOn(apiCheck) }
        }

        extensions.configure<MavenPublishBaseExtension> {
            configure(AndroidSingleVariantLibrary(JavadocJar.Empty(), SourcesJar.Sources(), "release"))
            publishToMavenCentral()
            if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
        }
    }
}
apiValidation {
    ignoredProjects += listOf("sample")
}
