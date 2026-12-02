plugins {
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.googleServices) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinSerialization) apply false
    alias(libs.plugins.sqldelight) apply false
}

// Sign-in settings, set at build time like the map style. Each one is a Gradle property
// (-P on the command line or in ~/.gradle/gradle.properties) or an environment variable.
// shared/ compiles them into BuildConfig, androidApp/ uses the redirect URI in the manifest.
extra["traveler.oidcIssuer"] =
    providers.gradleProperty("traveler.oidcIssuer")
        .orElse(providers.environmentVariable("TRAVELER_OIDC_ISSUER"))
        .orElse("https://traveller-auth.lucasain.dev/application/o/traveler-app/")
extra["traveler.apiBaseUrl"] =
    providers.gradleProperty("traveler.apiBaseUrl")
        .orElse(providers.environmentVariable("TRAVELER_API_BASE_URL"))
        .orElse("https://traveller.lucasain.dev")
extra["traveler.oidcRedirectUri"] =
    providers.gradleProperty("traveler.oidcRedirectUri")
        .orElse(providers.environmentVariable("TRAVELER_OIDC_REDIRECT_URI"))
        .orElse("ro.upb.traveler:/oauth2redirect")

// Dependency locking: every resolved version is recorded in gradle.lockfile of each module, so
// that builds are repeatable and OSV-Scanner (dependency-scan workflow) can read them.
// Refresh the lock files after a version change with:
//   ./gradlew resolveAndLockAll --write-locks
allprojects {
    dependencyLocking {
        lockAllConfigurations()
    }

    // The Android lint tool (build time only, not part of the app) comes with old Bouncy Castle
    // and Guava releases that have security advisories. Newer releases replace them.
    configurations.configureEach {
        // Guava 33.3.1 (ML Kit and CameraX of the QR scanner bring it) is affected by GHSA-xxph-c9ww-hj94
        // (CVE-2026-102554, high). 33.7.2 is the first fixed release. The app never deserializes Guava collections.
        if (name != "androidLintTool") {
            resolutionStrategy.eachDependency {
                if (requested.group == "com.google.guava" && requested.name == "guava") useVersion("33.7.2-android")
            }
        }
        if (name == "androidLintTool") {
            resolutionStrategy.eachDependency {
                when (requested.group) {
                    "org.bouncycastle" -> useVersion("1.85")
                    "com.google.guava" -> if (requested.name == "guava") useVersion("33.7.2-jre")
                }
            }
        }
    }
}

tasks.register("resolveAndLockAll") {
    description = "Resolves every resolvable configuration so that --write-locks records it."
    notCompatibleWithConfigurationCache("Resolves configurations at execution time.")
    doFirst {
        require(gradle.startParameter.isWriteDependencyLocks) {
            "Run with --write-locks."
        }
    }
    doLast {
        allprojects.forEach { project ->
            project.configurations
                .filter { it.isCanBeResolved }
                .forEach { configuration -> runCatching { configuration.resolve() } }
        }
    }
}
