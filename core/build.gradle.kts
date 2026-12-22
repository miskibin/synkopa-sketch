import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}
kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
dependencies {
    api(libs.serialization.json)
    implementation(libs.concentus) // Opus in plain Java
    compileOnly(libs.onnx.jvm) // the app brings the Android build of the same API
    testImplementation(libs.onnx.jvm)
    testImplementation(libs.junit)
}
