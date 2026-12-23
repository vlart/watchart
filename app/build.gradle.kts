import java.net.URI
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Only the allowlisted Android values below are packaged. Never load the API key here.
val localConfig = Properties().apply {
    for (name in listOf(".env.example", ".env")) {
        val file = rootProject.file(name)
        if (file.isFile) file.reader(Charsets.UTF_8).use { load(it) }
    }
}

fun config(name: String): String {
    val key = "WATCHART_$name"
    return providers.environmentVariable(key).orNull?.trim() ?: localConfig.getProperty(key, "").trim()
}

fun endpoint(name: String, token: String = ""): String {
    val value = config(name)
    if (token.isEmpty() && value.isEmpty()) return ""
    val uri = runCatching { URI(if (token.isEmpty()) value else value.replace(token, "1")) }.getOrNull()
    require(uri != null && uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
        uri.fragment == null && (token.isEmpty() || (value.split(token).size == 2 &&
            value.indexOf(token) >= "https://".length + uri.rawAuthority.length))) {
        "Проверьте WATCHART_$name в .env. Требуется HTTPS-адрес без логина и пароля" +
            if (token.isEmpty()) "." else " с одной подстановкой $token в пути или запросе."
    }
    return value
}

fun origin(name: String) = endpoint(name).also {
    require(it.isEmpty() || it.matches(Regex("https://[a-zA-Z0-9.-]+(:[0-9]+)?"))) {
        "WATCHART_$name must be a single HTTPS origin without a trailing slash"
    }
}

val appConfig = mapOf(
    "SEARCH_URL" to endpoint("SEARCH_URL", "{query}"),
    "SEASONS_URL" to endpoint("SEASONS_URL", "{id}"),
    "DETAILS_URL" to endpoint("DETAILS_URL", "{id}"),
    "FILM_URL" to endpoint("FILM_URL", "{id}"),
    "SERIES_URL" to endpoint("SERIES_URL", "{id}"),
    "PLAYER_ORIGIN" to origin("PLAYER_ORIGIN"),
    "VIEWER_ORIGIN" to origin("VIEWER_ORIGIN"),
    "ALTERNATE_VIEWER_ORIGIN" to origin("ALTERNATE_VIEWER_ORIGIN"),
    "CATALOG_SITE" to endpoint("CATALOG_SITE"),
    "KEY_BOT" to config("KEY_BOT").also {
        require(it.isEmpty() || it.matches(Regex("@[a-zA-Z0-9_]+"))) { "Проверьте WATCHART_KEY_BOT в .env" }
    }
)

android {
    namespace = "dev.watchart.tv"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.watchart.tv"
        minSdk = 23
        targetSdk = 35
        versionCode = 24
        versionName = "1.14.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        appConfig.forEach { (name, value) ->
            buildConfigField("String", name, "\"$value\"")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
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
