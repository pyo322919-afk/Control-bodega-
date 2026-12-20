plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "cl.emetelsur.bodegacontrol"
    compileSdk = 35
    defaultConfig {
        applicationId = "cl.emetelsur.bodegacontrol"
        minSdk = 24
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // Lector de códigos propio de la app (cámara + ZXing), sin Google Play Services.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // Informe programado: tarea que se ejecuta a la hora elegida aunque la app esté cerrada.
    implementation("androidx.work:work-runtime:2.10.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
