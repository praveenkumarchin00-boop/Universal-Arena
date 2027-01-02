plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "ai.universalarena.inference"
    compileSdk = 36
    defaultConfig {
        // Diagnostic package stays separate from both earlier installs.
        applicationId = "ai.universalarena.inference.diag2"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.3.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
dependencies {
    implementation("androidx.activity:activity-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    implementation(project(":llama-cpp"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
