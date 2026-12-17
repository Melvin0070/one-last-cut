import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.LibraryExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    base
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")
fun sdk(alias: String) = catalog.findVersion(alias).get().requiredVersion.toInt()

fun CommonExtension.sharedAndroidConfig() {
    compileSdk {
        version = release(sdk("androidCompileSdk")) { minorApiLevel = sdk("androidCompileSdkMinor") }
    }
    buildToolsVersion = catalog.findVersion("androidBuildTools").get().requiredVersion
    defaultConfig.minSdk = sdk("androidMinSdk")
    compileOptions.sourceCompatibility = JavaVersion.VERSION_17
    compileOptions.targetCompatibility = JavaVersion.VERSION_17
}

subprojects {
    plugins.withId("com.android.application") {
        extensions.configure<ApplicationExtension> { sharedAndroidConfig() }
        dependencies.add("testImplementation", rootProject.libs.kotlin.test.junit5)
    }
    plugins.withId("com.android.library") {
        extensions.configure<LibraryExtension> { sharedAndroidConfig() }
        dependencies.add("testImplementation", rootProject.libs.kotlin.test.junit5)
    }
    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        // Targeting a release rather than a toolchain lets the build run on Android Studio's bundled JDK.
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                jvmTarget = JvmTarget.JVM_17
                freeCompilerArgs.add("-Xjdk-release=17")
            }
        }
        dependencies.add("testImplementation", rootProject.libs.kotlin.test.junit5)
    }
    tasks.withType<Test>().configureEach { useJUnitPlatform() }
}

val checkThirdParty = tasks.register("checkThirdParty") {
    group = "verification"
    description = "Fails if a catalogue dependency is missing from THIRD_PARTY.md at its catalogue version."
    val libraries = catalog.libraryAliases.map { catalog.findLibrary(it).get().get() }
        .associate { "${it.module}" to it.versionConstraint.requiredVersion }
    val plugins = catalog.pluginAliases.map { catalog.findPlugin(it).get().get() }
        .associate { it.pluginId to it.version.requiredVersion }
    val expected = libraries + plugins
    val notice = layout.projectDirectory.file("THIRD_PARTY.md")
    inputs.property("expected", expected)
    inputs.file(notice)
    doLast {
        val rows = notice.asFile.readLines().filter { it.startsWith("|") }
        val missing = expected.filterNot { (id, version) ->
            rows.any { row ->
                val cells = row.split("|").map(String::trim)
                "`$id`" in cells && (version.isEmpty() || version in cells)
            }
        }
        if (missing.isNotEmpty()) {
            throw GradleException("Add to THIRD_PARTY.md (name, version, licence, URL, use): $missing")
        }
    }
}

tasks.named("check") { dependsOn(checkThirdParty) }
