plugins {
    id("java-library")
    alias(libs.plugins.jetbrains.kotlin.jvm)
}
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}
kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11
    }
}
dependencies {
    // The evaluation runs on the desktop JVM and needs the OpenCV natives (nu.pattern.OpenCV),
    // which the Android-only :opencv-minimal:java does not contain. Use the desktop OpenCV
    // instead and keep the minimal one off the runtime classpath to avoid duplicate classes.
    implementation(project(":imageprocessing")) {
        exclude(module = "java")
    }
    implementation(libs.opencvjava)
}
