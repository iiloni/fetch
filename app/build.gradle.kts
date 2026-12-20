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

// GeckoView's native libraries are stored uncompressed (about 200 MB per ABI), so an APK
// should carry as few ABIs as it needs. -Pfetch.abi=<abi> packages that ABI alone in any
// variant: `./scripts/dev.sh android` passes the connected device's, for devDebug and, with
// --static, devRelease. Without it, debug builds keep the 64-bit ABIs every supported device
// and the emulator use, and release builds keep them all.
val geckoAbis = listOf("arm64-v8a", "x86_64", "armeabi-v7a", "x86")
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
        create("preview") {
            dimension = "channel"
            applicationIdSuffix = ".preview"
            resValue("string", "app_name", "Fetch Preview")
        }
        create("stable") {
            dimension = "channel"
            applicationId = "org.iloni.fetch"
            resValue("string", "app_name", "Fetch")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signing is configured by the release workflow (ADR 0005); local preview and stable
            // release builds are unsigned. The dev flavor signs with the debug key (above).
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

    testOptions {
        unitTests.isIncludeAndroidResources = true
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
            .addAll(geckoAbis.filterNot { it in keep }.map { "lib/$it/**" })
    }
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
}
