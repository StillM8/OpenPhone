plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.stillm8.openphone"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.stillm8.openphone"
        minSdk = 30
        targetSdk = 35
        versionCode = 26
        versionName = "0.17.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":links"))
    // Tries IPv4 and IPv6 at once. The one in Android waits on a broken IPv6 for 15 seconds an address.
    implementation("com.squareup.okhttp3:okhttp:5.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
