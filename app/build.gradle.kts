import com.android.build.api.artifact.SingleArtifact
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

fun optIn(name: String) = providers.gradleProperty(name).map { it.toBooleanStrict() }.getOrElse(false)

// Decision 0033. Apps that target Android 17 must declare the NPU to open it directly.
val target37 = optIn("olc.target37")

android {
    namespace = "com.onelastcut.app"
    sourceSets.named("test") { resources.srcDir(rootProject.file("testdata/scenes")) }
    if (optIn("olc.enableLiteRtGpu")) {
        sourceSets.named("debug") { manifest.srcFile("src/litertGpu/AndroidManifest.xml") }
    } else if (optIn("olc.enableLiteRtCpu")) {
        sourceSets.named("debug") { manifest.srcFile("src/litertCpu/AndroidManifest.xml") }
    }
    defaultConfig {
        applicationId = "com.onelastcut.app"
        targetSdk = (if (target37) libs.versions.androidNpuTargetSdk else libs.versions.androidTargetSdk).get().toInt()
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

/** The two variants differ only here, so a build that mixes them up must not pass. */
@CacheableTask
abstract class CheckTargetManifest : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:Input
    abstract val expectedTarget: Property<String>

    @get:Input
    abstract val declaresNpu: Property<Boolean>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val android = "http://schemas.android.com/apk/res/android"
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val manifest = factory.newDocumentBuilder().parse(mergedManifest.get().asFile)
        fun all(tag: String) = manifest.getElementsByTagName(tag).let { found ->
            List(found.length) { found.item(it) as Element }
        }
        val target = all("uses-sdk").single().getAttributeNS(android, "targetSdkVersion")
        if (target != expectedTarget.get()) {
            throw GradleException("The merged manifest targets $target, not ${expectedTarget.get()}")
        }
        val npu = all("uses-feature").filter { it.getAttributeNS(android, "name") == "android.hardware.npu" }
            .map { it.getAttributeNS(android, "required") }
        val expected = if (declaresNpu.get()) listOf("false") else emptyList()
        if (npu != expected) {
            throw GradleException("android.hardware.npu is declared with required=$npu, expected $expected (0033)")
        }
        report.get().asFile.writeText("target $target, NPU declared: ${npu.isNotEmpty()}\n")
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
    val checkTarget = tasks.register<CheckTargetManifest>(
        "check${variant.name.replaceFirstChar(Char::uppercase)}TargetManifest",
    ) {
        mergedManifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
        expectedTarget = (if (target37) libs.versions.androidNpuTargetSdk else libs.versions.androidTargetSdk)
        declaresNpu = target37
        report = layout.buildDirectory.file("reports/target-manifest/${variant.name}.txt")
    }
    val withLiteRt = variant.buildType == "debug" && (optIn("olc.enableLiteRtCpu") || optIn("olc.enableLiteRtGpu"))
    if (target37) {
        variant.sources.manifests.addStaticManifestFile("src/target37/AndroidManifest.xml")
    } else if (withLiteRt) {
        variant.sources.manifests.addStaticManifestFile("src/noNpu/AndroidManifest.xml")
    }
    tasks.named("check") { dependsOn(checkOffline, checkTarget) }
}
