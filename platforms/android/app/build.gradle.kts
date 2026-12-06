plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}

googleServices {
    missingGoogleServicesStrategy = com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy.IGNORE
}

val useDeviceKeyForCommands = providers.gradleProperty("phoneGatewayUseDeviceKeyForCommands")
    .orNull?.toBooleanStrictOrNull() ?: false

android {
    buildFeatures {
        buildConfig = true
    }
    namespace = "io.phonegateway.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.phonegateway.android"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a") }
        buildConfigField("boolean", "USE_DEVICE_KEY_FOR_COMMANDS", useDeviceKeyForCommands.toString())

        // Optional distinct installation identity for development/compatibility checks.
        providers.gradleProperty("phoneGatewayApplicationIdSuffix").orNull?.let { suffix ->
            require(Regex("^\\.[a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*)*$").matches(suffix)) {
                "Invalid phoneGatewayApplicationIdSuffix"
            }
            applicationIdSuffix = suffix
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation("com.google.firebase:firebase-messaging:25.0.1")
    implementation("androidx.work:work-runtime:2.11.1")
}
