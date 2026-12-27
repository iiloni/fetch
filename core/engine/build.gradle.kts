plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "org.iloni.fetch.core.engine"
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
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
    }

    buildFeatures {
        compose = true
    }

    // FakeBrowserEngine, FakeEngineSession and FakeExtensionManager, for other modules' tests.
    testFixtures {
        enable = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // GeckoView stays behind this module's adapter: nothing else depends on it directly.
    implementation(libs.geckoview)
    // Only SvgIconService may use it, in its isolated process.
    implementation(libs.androidsvg)
    // Session state is exposed as StateFlow.
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    // EngineSurface is a composable.
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    implementation(libs.compose.foundation)
    // The types of GeckoView's listener for the keyboard, which its own metadata leaves out.
    implementation(libs.androidx.core.ktx)

    testFixturesApi(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // Intent parsing and package manager lookups (AndroidExternalApps) need Android's classes.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    // The installer parses AMO's answers with org.json, which android.jar only stubs.
    testImplementation(libs.json)
}
