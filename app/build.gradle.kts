import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// How Google and GitHub know this app. They are not in the code, but not secret either: everyone who has the app has them.
// From the environment, or from local.properties. Without them people are asked to make their own.
val mine = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
fun mine(name: String) = System.getenv(name)?.ifEmpty { null } ?: mine.getProperty(name).orEmpty()

android {
    namespace = "com.stillm8.openphone"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.stillm8.openphone"
        minSdk = 30
        targetSdk = 35
        versionCode = 26
        versionName = "0.17.0"
        for (name in listOf("GOOGLE_ID", "GOOGLE_SECRET", "GITHUB_ID", "GITHUB_SECRET")) buildConfigField("String", name, "\"${mine("LINKS_$name").filter { it.isLetterOrDigit() || it in "-_." }}\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":links"))
    // Tries IPv4 and IPv6 at once. The one in Android waits on a broken IPv6 for 15 seconds an address.
    implementation("com.squareup.okhttp3:okhttp:5.0.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
