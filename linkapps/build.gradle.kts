plugins {
    alias(libs.plugins.android.application)
}

// Apps for the end-to-end tests to find beside Fetch, which `dev.sh e2e` installs on its emulator. They
// are packages of their own because Android shows an app those that instrument it, whatever its
// `<queries>` say: a stand-in within the tests would be visible to Fetch where a real app is not.
android {
    namespace = "org.iloni.fetch.linkapps"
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
        applicationId = "org.iloni.fetch.linkapps"
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.targetSdk
                .get()
                .toInt()
        versionCode = 1
        versionName = "1"
    }

    flavorDimensions += "kind"
    productFlavors {
        // Owns a few domains and nothing else.
        create("owner") {
            dimension = "kind"
            applicationIdSuffix = ".owner"
        }
        // Opens every web address, and owns a domain too.
        create("browser") {
            dimension = "kind"
            applicationIdSuffix = ".browser"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.jvmTarget.get())
    }
}
