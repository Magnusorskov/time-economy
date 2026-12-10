plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

android {
    namespace = "app.timeeconomy"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.timeeconomy"
        minSdk = 29
        targetSdk = 35
        // One more per commit, so each install is a newer version (1 when git isn't available).
        versionCode = providers.exec {
            commandLine("git", "rev-list", "--count", "HEAD")
            isIgnoreExitValue = true
        }.standardOutput.asText.map { it.trim().toIntOrNull() ?: 1 }.getOrElse(1)
        versionName = "0.1.0"

        // Publishable values (safe to ship in the app); row-level security protects the data.
        buildConfigField("String", "SUPABASE_URL", "\"https://xcfxtqlylotgoehlaglg.supabase.co\"")
        buildConfigField("String", "SUPABASE_KEY", "\"sb_publishable_4QnZTJ6jC_k1fdUMH5iJIQ_4wtIVRkm\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Sideloaded: sign release builds with your own keystore.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))

    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // Long-press and drag to reorder (lists and the Today grid).
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-service:2.9.0")
    implementation("androidx.navigation:navigation-compose:2.9.0")

    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    ksp("androidx.room:room-compiler:2.7.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Garmin watch link (M6), through Garmin Connect Mobile.
    implementation("com.garmin.connectiq:ciq-companion-app-sdk:2.4.0@aar")

    implementation("com.google.dagger:hilt-android:2.56.2")
    ksp("com.google.dagger:hilt-compiler:2.56.2")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")
}
