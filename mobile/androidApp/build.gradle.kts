import java.net.URI
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(projects.shared)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.foundation)
}

android {
    namespace = "ro.upb.traveler"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "ro.upb.traveler"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        // The scheme of the redirect URI of the sign-in, for the intent filter of MainActivity. It is the same
        // setting that shared/ compiles into BuildConfig (see the root build.gradle.kts).
        @Suppress("UNCHECKED_CAST")
        val redirect = URI((rootProject.extra["traveler.oidcRedirectUri"] as Provider<String>).get())
        manifestPlaceholders["oidcRedirectScheme"] = redirect.scheme
    }
    androidResources {
        // Romanian is the default language, English is the other one.
        localeFilters += listOf("ro", "en")
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}
