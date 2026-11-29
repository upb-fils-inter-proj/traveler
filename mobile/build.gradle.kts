plugins {
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.sqldelight) apply false
}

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
