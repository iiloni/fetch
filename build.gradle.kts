plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.spotless)
}

allprojects {
    tasks.withType<Test>().configureEach {
        // The optimizing compiler takes more than 1 GB for Robolectric's code and saves no time. Without it
        // the JVM reserves 48 MB for compiled code, which fills up and makes tests fail.
        jvmArgs("-XX:TieredStopAtLevel=1", "-XX:ReservedCodeCacheSize=256m")
    }
}

// One formatter configuration for every module, independent of which plugins a module applies.
spotless {
    val ktlintVersion = libs.versions.ktlint.get()
    kotlin {
        target("**/*.kt")
        targetExclude("**/build/**", "**/.gradle/**", "**/.kotlin/**")
        ktlint(ktlintVersion)
            .customRuleSets(listOf("io.nlopez.compose.rules:ktlint:${libs.versions.composeRules.get()}"))
    }
    kotlinGradle {
        target("*.gradle.kts", "**/*.gradle.kts")
        targetExclude("**/build/**", "**/.gradle/**", "**/.kotlin/**")
        ktlint(ktlintVersion)
    }
}
