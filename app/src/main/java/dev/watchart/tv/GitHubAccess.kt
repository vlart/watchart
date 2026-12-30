package dev.watchart.tv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal const val DATABASE_REPO = "vlart/wa-database"
private const val API = "https://api.github.com/repos/$DATABASE_REPO"
private const val LOGIN = "https://github.com/login"
private const val KEY = "watchart.github"
internal class GitHubFailure(val reason: String) : IOException()

internal fun githubRequest(url: String, bearer: String? = null, form: Map<String, String>? = null,
                           asset: Boolean = false, limit: Int = 1024 * 1024): ByteArray {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 12_000
        connection.readTimeout = 25_000
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "WatchArt-Lab")
        connection.setRequestProperty("Accept", if (asset) "application/octet-stream" else "application/json")
        if (bearer != null) {
            require(url == API || url.startsWith("$API/"))
            connection.setRequestProperty("Authorization", "Bearer $bearer")
        }
        if (form != null) {
            require(url.startsWith("$LOGIN/"))
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.outputStream.use { out ->
                out.write(form.entries.joinToString("&") { (k,v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }.toByteArray())
            }
        }
        when (connection.responseCode) {
            200 -> Unit
            302 -> {
                // GitHub signs a temporary download URL. Never forward the token.
                require(asset && bearer != null)
                val next = URL(connection.getHeaderField("Location"))
                require(next.protocol == "https" && next.host.endsWith(".githubusercontent.com"))
                return githubRequest(next.toString(), asset = true, limit = limit)
            }
            401 -> throw GitHubFailure("Авторизация истекла. Подключите GitHub заново.")
            404 -> throw GitHubFailure("Нет доступа к $DATABASE_REPO")
            else -> throw GitHubFailure("GitHub вернул ошибку ${connection.responseCode}")
        }
        return connection.inputStream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(output.size() + n <= limit)
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        }
    } finally {
        connection.disconnect()
    }
}

internal fun repository(path: String, token: String) =
    JSONObject(githubRequest(API + path, token).toString(Charsets.UTF_8))

internal fun checkRepository(token: String) {
    val repo = repository("", token)
    if (!repo.getBoolean("private") || repo.getString("full_name") != DATABASE_REPO)
        throw GitHubFailure("Требуется приватный $DATABASE_REPO")
}

internal fun pollInterval(error: String, seconds: Long): Long = when (error) {
    "authorization_pending" -> seconds
    "slow_down" -> seconds + 5
    "access_denied" -> throw GitHubFailure("Вход отклонён")
    "expired_token" -> throw GitHubFailure("Код истёк. Запросите новый.")
    else -> throw GitHubFailure("GitHub не подтвердил вход. Подключитесь заново.")
}

internal class GitHubAccess(context: Context) {
    private val prefs = context.getSharedPreferences(KEY, Context.MODE_PRIVATE)
    private val client = context.getString(R.string.github_client_id)
    val connected get() = prefs.contains("session")

    private fun exchange(vararg fields: Pair<String,String>): JSONObject {
        val form = mapOf("client_id" to client, *fields)
        val json = JSONObject(githubRequest("$LOGIN/oauth/access_token", form = form).toString(Charsets.UTF_8))
        if (json.has("access_token")) {
            require(json.getString("access_token").isNotBlank())
            json.put("until", if (json.has("expires_in")) System.currentTimeMillis() +
                1000L * json.getLong("expires_in") else Long.MAX_VALUE)
        }
        return json
    }

    suspend fun login(show: suspend (String) -> Unit) {
        if (client.isBlank()) throw GitHubFailure("Для этой сборки Lab ещё не настроен GitHub App.")
        val json = JSONObject(githubRequest("$LOGIN/device/code", form = mapOf("client_id" to client))
            .toString(Charsets.UTF_8))
        require(json.getString("verification_uri") == "$LOGIN/device")
        val end = android.os.SystemClock.elapsedRealtime() + json.getLong("expires_in") * 1000
        var interval = json.optLong("interval", 5).coerceAtLeast(1)
        show(json.getString("user_code"))
        while (true) {
            delay(interval * 1000)
            if (android.os.SystemClock.elapsedRealtime() >= end) throw GitHubFailure("Код истёк. Запросите новый.")
            val session = exchange("device_code" to json.getString("device_code"),
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")
            if (!session.has("access_token")) {
                interval = pollInterval(session.optString("error"), interval)
                continue
            }
            checkRepository(session.getString("access_token"))
            currentCoroutineContext().ensureActive()
            store(session)
            return
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(KEY, null) as? SecretKey ?:
            KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
    }

    private fun store(session: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val value = cipher.iv + cipher.doFinal(session.toString().toByteArray())
        check(prefs.edit().putString("session", Base64.encodeToString(value, Base64.NO_WRAP)).commit())
    }

    fun token(): String {
        val value = Base64.decode(prefs.getString("session", null) ?: error("No session"), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, value, 0, 12))
        val session = JSONObject(cipher.doFinal(value, 12, value.size - 12).toString(Charsets.UTF_8))
        if (session.getLong("until") > System.currentTimeMillis() + 60_000) return session.getString("access_token")
        val refresh = session.optString("refresh_token")
        if (refresh.isBlank()) throw GitHubFailure("Подключите GitHub заново.")
        val next = exchange("grant_type" to "refresh_token", "refresh_token" to refresh)
        if (!next.has("access_token")) throw GitHubFailure("Подключите GitHub заново.")
        store(next)
        return next.getString("access_token")
    }

    fun disconnect() {
        check(prefs.edit().clear().commit())
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(KEY)
    }
}
