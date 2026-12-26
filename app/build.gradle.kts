import com.android.build.api.artifact.SingleArtifact
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.onelastcut.app"
    sourceSets.named("test") { resources.srcDir(rootProject.file("testdata/scenes")) }
    fun optIn(name: String) = providers.gradleProperty(name).map { it.toBooleanStrict() }.getOrElse(false)
    if (optIn("olc.enableLiteRtNpu")) {
        sourceSets.named("debug") { manifest.srcFile("src/litertNpu/AndroidManifest.xml") }
        packaging.jniLibs {
            // The Hexagon side opens its skel library by file path, so the libraries must be extracted on install.
            useLegacyPackaging = true
            // qnn-runtime carries every backend and Hexagon generation, 248 MB. Keep HTP for V81 and V85:
            // the 8 Elite Gen 5, and the newest set, which is our best reading of the Final's Gen 6.
            // The shim reaches the delegate through its C entry points, so Qualcomm's own JNI library is unused.
            excludes += listOf(
                "**/libQnnGpu.so",
                "**/libQnnDsp*.so",
                "**/libQnnHtpV6*.so",
                "**/libQnnHtpV7*.so",
                "**/libqnn_delegate_jni.so",
            )
        }
    } else if (optIn("olc.enableLiteRtGpu")) {
        sourceSets.named("debug") { manifest.srcFile("src/litertGpu/AndroidManifest.xml") }
    } else if (optIn("olc.enableLiteRtCpu")) {
        sourceSets.named("debug") { manifest.srcFile("src/litertCpu/AndroidManifest.xml") }
    }
    defaultConfig {
        applicationId = "com.onelastcut.app"
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "com.onelastcut.app.DebugPreviewInstrumentation"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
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

    implementation(libs.androidx.camera.compose)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage)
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

@CacheableTask
abstract class CheckMarkerKitApk : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourcePdf: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val apkDirectory: DirectoryProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val source = sourcePdf.get().asFile
        val expected = source.readBytes()
        val apk = apkDirectory.get().asFile.walkTopDown().single { it.isFile && it.extension == "apk" }
        ZipFile(apk).use { zip ->
            val entry = zip.getEntry("assets/${source.name}")
                ?: throw GradleException("${apk.name} is missing the marker kit PDF")
            val actual = zip.getInputStream(entry).use { it.readBytes() }
            if (!actual.contentEquals(expected)) {
                throw GradleException("The marker kit in ${apk.name} differs from kit/${source.name}")
            }
        }
        report.get().asFile.writeText("${apk.name} contains an exact copy of kit/${source.name}\n")
    }
}

@CacheableTask
abstract class GenerateMarkerKitAssets : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val sourcePdf: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val source = sourcePdf.get().asFile
        source.copyTo(outputDirectory.file(source.name).get().asFile, overwrite = true)
    }
}

val markerKitPdf = rootProject.layout.projectDirectory.file("kit/marker-kit.pdf")

androidComponents.onVariants { variant ->
    val variantTitle = variant.name.replaceFirstChar(Char::uppercase)
    val generateKit = tasks.register<GenerateMarkerKitAssets>(
        "generate${variantTitle}MarkerKitAssets",
    ) {
        sourcePdf.set(markerKitPdf)
    }
    variant.sources.assets!!.addGeneratedSourceDirectory(generateKit, GenerateMarkerKitAssets::outputDirectory)
    val checkKit = tasks.register<CheckMarkerKitApk>("check${variantTitle}MarkerKitApk") {
        sourcePdf.set(markerKitPdf)
        apkDirectory.set(variant.artifacts.get(SingleArtifact.APK))
        report.set(layout.buildDirectory.file("reports/marker-kit/${variant.name}.txt"))
    }
    if (variant.buildType == "debug") tasks.named("check") { dependsOn(checkKit) }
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
