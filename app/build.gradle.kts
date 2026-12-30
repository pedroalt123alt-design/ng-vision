plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.novavision.studio"
    compileSdk = 34
    defaultConfig { applicationId = "com.novavision.studio"; minSdk = 29; targetSdk = 34; versionCode = 1; versionName = "0.1" }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.0")
    val m = "1.4.1"
    listOf("exoplayer", "ui", "transformer", "effect", "common").forEach { implementation("androidx.media3:media3-$it:$m") }
}
