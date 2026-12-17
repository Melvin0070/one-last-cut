import com.android.build.api.artifact.SingleArtifact

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.onelastcut.app"
    defaultConfig {
        applicationId = "com.onelastcut.app"
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    implementation(project(":orders"))
    implementation(project(":speech"))
    implementation(project(":vision:reading"))
    implementation(project(":vision:rectify"))
    implementation(project(":vision:capture"))
    implementation(project(":core:planning"))

    // The fakes ship in the app only until AppGraph has real modules to wire; then this becomes testImplementation.
    implementation(testFixtures(project(":core:model")))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.kotlinx.coroutines.test)
}

@CacheableTask
abstract class CheckOfflineManifest : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        if ("android.permission.INTERNET" in mergedManifest.get().asFile.readText()) {
            throw GradleException(
                "The merged manifest requests android.permission.INTERNET (decision 0002 forbids it). " +
                    "Look in app/build/outputs/logs/manifest-merger-*-report.txt for what added it.",
            )
        }
        report.get().asFile.writeText("offline\n")
    }
}

// The merged manifest is checked, not the source one, because a library can add the permission too.
androidComponents.onVariants { variant ->
    val checkOffline = tasks.register<CheckOfflineManifest>(
        "check${variant.name.replaceFirstChar(Char::uppercase)}OfflineManifest",
    ) {
        mergedManifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
        report = layout.buildDirectory.file("reports/offline-manifest/${variant.name}.txt")
    }
    tasks.named("check") { dependsOn(checkOffline) }
}
