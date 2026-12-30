plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.watchart.tv"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.watchart.tv"
        minSdk = 23
        resValue("string", "app_label", "Watchart")
        resValue("bool", "ratings_preview", "false")
        targetSdk = 35
        versionCode = 24
        versionName = "1.14.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    if (providers.gradleProperty("pluginLab").isPresent) {
        buildTypes.getByName("debug") {
            applicationIdSuffix = ".pluginlab"
            resValue("string", "app_label", "WatchArt Lab")
            if (providers.gradleProperty("ratingsPreview").orNull == "true") {
                resValue("bool", "ratings_preview", "true")
            }
        }
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":media"))
    implementation(project(":plugins:poiskkino"))
    val compose = platform("androidx.compose:compose-bom:2025.06.01")
    implementation(compose)
    implementation("androidx.tvprovider:tvprovider:1.0.0")
    implementation("androidx.webkit:webkit:1.13.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.tv:tv-material:1.0.1")
    implementation("io.coil-kt:coil-compose:2.7.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    androidTestImplementation(compose)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
