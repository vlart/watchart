import java.net.URI
import java.util.Properties

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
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
    namespace = "dev.watchart.poiskkino"
    compileSdk = 35
    buildFeatures { buildConfig = true }
    defaultConfig {
        minSdk = 23
        appConfig.forEach { (name, value) ->
            buildConfigField("String", name, "\"$value\"")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":media"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
