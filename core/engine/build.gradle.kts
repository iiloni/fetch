plugins {
    alias(libs.plugins.android.library)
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
}

dependencies {
    // GeckoView stays behind this module's adapter: nothing else depends on it directly.
    implementation(libs.geckoview)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
