import com.android.build.api.artifact.SingleArtifact

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release CI passes FETCH_VERSION_CODE (1,200,000,000 plus the release run number) and
// FETCH_VERSION_NAME. Local and debug builds use the base values.
val fetchVersionCode =
    providers
        .environmentVariable("FETCH_VERSION_CODE")
        .map { value ->
            val code = requireNotNull(value.trim().toIntOrNull()) { "FETCH_VERSION_CODE must be an integer: $value" }
            require(code in 1..2_100_000_000) { "FETCH_VERSION_CODE must be between 1 and 2100000000: $code" }
            code
        }.orElse(1_200_000_001)
val fetchVersionName = providers.environmentVariable("FETCH_VERSION_NAME").orElse("0.1.0")

// The Release workflow decodes the release key to ANDROID_KEYSTORE_PATH and passes its
// passwords and alias (docs/releases.md). Only then are preview and stable release builds
// signed; without it they stay unsigned, and dev keeps the debug key (ADR 0005). A signed build
// must carry a released version, in Fetch's version code range. The companion apps read the
// same variables, so a shell that exports them for one of those leaves every build here that
// requests no preview or stable release task alone.
val requestsSignedRelease =
    gradle.startParameter.taskNames.any {
        it.contains("release", ignoreCase = true) && !it.contains("devrelease", ignoreCase = true)
    }
val releaseKeystorePath =
    providers
        .environmentVariable("ANDROID_KEYSTORE_PATH")
        .orNull
        ?.takeIf { it.isNotBlank() && requestsSignedRelease }
        ?.also { path ->
            val missing =
                listOf("ANDROID_KEYSTORE_PASSWORD", "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD")
                    .filter { providers.environmentVariable(it).orNull.isNullOrEmpty() }
            require(missing.isEmpty()) { "ANDROID_KEYSTORE_PATH is set, so release signing also needs $missing." }
            require(file(path).isFile) { "ANDROID_KEYSTORE_PATH does not name a file." }
            val code = providers.environmentVariable("FETCH_VERSION_CODE").orNull?.let { fetchVersionCode.get() }
            require(code != null && code in 1_200_000_001..1_299_999_999) {
                "A signed release needs FETCH_VERSION_CODE between 1200000001 and 1299999999."
            }
            require(!providers.environmentVariable("FETCH_VERSION_NAME").orNull.isNullOrBlank()) {
                "A signed release needs FETCH_VERSION_NAME."
            }
        }

// GeckoView's native libraries are about 180 MB per ABI (debug builds compress them; see the
// packaging below), so an APK should carry as few ABIs as it needs. -Pfetch.abi=<abi> packages
// that ABI alone in any variant: `./scripts/dev.sh android` passes the connected device's, for devDebug and, with
// --static, devRelease. Without it, debug builds keep the 64-bit ABIs every supported device
// and the emulator use, and release builds keep them all. GeckoView ships no x86 (or other)
// libraries, so those ABIs, which some AndroidX libraries still carry, are always dropped:
// otherwise Android could install the universal APK on an x86 device the engine cannot run on.
val geckoAbis = listOf("arm64-v8a", "x86_64", "armeabi-v7a")
val engineLessAbis = listOf("x86", "armeabi", "mips", "mips64", "riscv64")
require(!providers.gradleProperty("fetch.debugAbi").isPresent) {
    "fetch.debugAbi was renamed to fetch.abi, which applies to release builds too."
}
val singleAbi =
    providers.gradleProperty("fetch.abi").map { abi ->
        require(abi in geckoAbis) { "fetch.abi must be one of $geckoAbis: $abi" }
        abi
    }

// GeckoView is one multi-ABI AAR. Release builds split it into an arm64-v8a APK plus a
// universal one; splitting debug builds would only package the app twice. Builds that
// request a release task split automatically unless fetch.abi picks a single ABI;
// -Pfetch.abiSplits=true|false overrides.
val abiSplits =
    providers
        .gradleProperty("fetch.abiSplits")
        .map(String::toBoolean)
        .orElse(
            !singleAbi.isPresent &&
                gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) },
        )
require(!(abiSplits.get() && singleAbi.isPresent)) {
    "fetch.abi packages one ABI, so it cannot be combined with fetch.abiSplits=true."
}

android {
    namespace = "org.iloni.fetch"
    compileSdk {
        version =
            release(
                libs.versions.compileSdk
                    .get()
                    .toInt(),
            ) {
                minorApiLevel =
                    libs.versions.compileSdkMinor
                        .get()
                        .toInt()
            }
    }

    signingConfigs {
        if (releaseKeystorePath != null) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").get()
            }
        }
    }

    defaultConfig {
        applicationId = "org.iloni.fetch"
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.targetSdk
                .get()
                .toInt()
        versionCode = fetchVersionCode.get()
        versionName = fetchVersionName.get()
        // The end-to-end tests (src/androidTest). Run them with `./scripts/dev.sh e2e` alone:
        // Gradle's connected tests run on every attached device and uninstall the app after.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "channel"
    productFlavors {
        create("dev") {
            dimension = "channel"
            isDefault = true
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            resValue("string", "app_name", "Fetch Dev")
            // Dev builds are never published (ADR 0005). Signing devRelease with the debug key
            // lets `./scripts/dev.sh android --static` install an optimized build over devDebug
            // and keep its tabs, history and settings. A signing config on the release build
            // type would take precedence; preview and stable stay unsigned outside CI.
            signingConfig = signingConfigs.getByName("debug")
        }
        // The debug build type keeps the debug key, so only their release builds take the
        // release key, and only when the workflow provides it.
        create("preview") {
            dimension = "channel"
            applicationIdSuffix = ".preview"
            resValue("string", "app_name", "Fetch Preview")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        create("stable") {
            dimension = "channel"
            applicationId = "org.iloni.fetch"
            resValue("string", "app_name", "Fetch")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // No signing config here: it would override the flavors'. Preview and stable sign
            // with the release key only in the Release workflow (above); dev with the debug key.
        }
    }

    splits {
        abi {
            isEnable = abiSplits.get()
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }

    androidResources {
        // GeckoView reads omni.ja (its chrome and JavaScript, 15 MB) in place from the APK; a
        // deflated copy would have to be inflated before the engine starts. Its entries are
        // already compressed, so storing it costs about 0.6 MB. Firefox for Android does the same.
        noCompress += ".ja"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Two processes on GitHub only: elsewhere, scripts/build-memory.py sets memory aside for one (docs/ci.md).
        val isOnGitHub = providers.environmentVariable("GITHUB_ACTIONS").orNull == "true"
        unitTests.all { it.maxParallelForks = if (isOnGitHub) 2 else 1 }
    }

    lint {
        // One lint run over the app covers the core modules too.
        checkDependencies = true
        abortOnError = true
        warningsAsErrors = false
        // The universal release APK carries x86_64; only the extra split is arm64-only.
        disable += "ChromeOsAbiSupport"
    }
}

val debugAbis = setOf("arm64-v8a", "x86_64")

androidComponents {
    onVariants { variant ->
        val keep =
            singleAbi.map(::setOf).getOrElse(
                if (variant.buildType == "debug") debugAbis else geckoAbis.toSet(),
            )
        variant.packaging.jniLibs.excludes
            .addAll((geckoAbis.filterNot { it in keep } + engineLessAbis).map { "lib/$it/**" })
        // Debug builds deflate GeckoView's libraries (about 180 MB per ABI, to about 75 MB) and
        // their unminified dex (about 50 MB), so every `dev.sh android` push and install is
        // about half as long; Android extracts them at install. Release builds keep AGP's
        // default and store both uncompressed: Android maps them from the APK, so the installed
        // app holds one copy (about 205 MB for arm64-v8a) instead of the APK plus an extracted
        // one (about 275 MB). The libraries are stripped and their ELF segments 16 KB aligned,
        // so either way loads on 16 KB page devices.
        val compressCode = variant.buildType == "debug"
        variant.packaging.jniLibs.useLegacyPackaging
            .set(compressCode)
        variant.packaging.dex.useLegacyPackaging
            .set(compressCode)
    }
}

// `check` builds no release, so files that only a release build needs would never reach the Gradle
// cache that main's CI writes: each Release run would download them again, and one refused download
// ends it. `check` runs this task too, which downloads them and builds nothing. Its name must not
// contain "release", which would split and sign the APKs of the whole invocation (above).
tasks.register("downloadPublishedDependencies") {
    description = "Downloads the dependencies of the published release builds without building them."
    val downloads =
        listOf("previewReleaseRuntimeClasspath", "stableReleaseRuntimeClasspath", "composeMappingProducerClasspath")
            .map { name ->
                configurations
                    .getByName(name)
                    .incoming
                    .artifactView { componentFilter { it is ModuleComponentIdentifier } }
                    .files
            }
    doLast { downloads.forEach { it.files } }
}

dependencies {
    implementation(project(":core:design"))
    implementation(project(":core:engine"))
    implementation(project(":core:data"))

    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.window)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(testFixtures(project(":core:engine")))
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.compose.ui.test.junit4)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.uiautomator)
}

/**
 * Takes the mark of a debug build off the manifest. Android ignores what it compiled of an app that has it, so with it the
 * end-to-end tests take a third longer (scripts/e2e.py). All else stays the debug build, from the same caches:
 * `isDebuggable = false` would build another Fetch, and optimize its code.
 */
abstract class NotDebuggable : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:OutputFile
    abstract val changed: RegularFileProperty

    @TaskAction
    fun change() {
        val mark = "android:debuggable=\"true\""
        val text = manifest.get().asFile.readText()
        check(mark in text) { "The debug build's manifest does not say that it is debuggable" }
        changed.get().asFile.writeText(text.replace(mark, "android:debuggable=\"false\""))
    }
}

if (providers.gradleProperty("fetch.notDebuggable").isPresent) {
    androidComponents.onVariants(androidComponents.selector().withName("devDebug")) { variant ->
        val task = tasks.register<NotDebuggable>("notDebuggableDevDebug")
        variant.artifacts
            .use(task)
            .wiredWithFiles(NotDebuggable::manifest, NotDebuggable::changed)
            .toTransform(SingleArtifact.MERGED_MANIFEST)
    }
}
