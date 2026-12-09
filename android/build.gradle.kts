// Plugins are put on the classpath here (not in a `plugins {}` block) so the Android ones are
// only resolved when an Android SDK is present. Without one, `:core` still builds and tests.
val hasAndroidSdk = System.getenv("ANDROID_HOME") != null ||
    System.getenv("ANDROID_SDK_ROOT") != null ||
    file("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }

buildscript {
    val hasSdk = System.getenv("ANDROID_HOME") != null ||
        System.getenv("ANDROID_SDK_ROOT") != null ||
        rootDir.resolve("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.1.21")
        if (hasSdk) {
            classpath("com.android.tools.build:gradle:8.10.1")
            classpath("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.1.21")
            classpath("com.google.devtools.ksp:symbol-processing-gradle-plugin:2.1.21-2.0.1")
            classpath("com.google.dagger:hilt-android-gradle-plugin:2.56.2")
        }
    }
}

if (!hasAndroidSdk) logger.lifecycle("No Android SDK found: building :core only.")
