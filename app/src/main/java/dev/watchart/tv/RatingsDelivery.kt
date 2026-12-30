package dev.watchart.tv

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun verifiedArchive(manifest: JSONObject, tag: String, bytes: ByteArray) {
    require(tag.matches(Regex("ratings-[0-9]{8}-[1-9][0-9]*")))
    require(manifest.getInt("schema") == 1 && manifest.getString("version") == tag)
    require(bytes.size == manifest.getInt("bytes"))
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    require(hash == manifest.getString("sha256"))
}

private val versions = compareBy<String>({ it.substringBeforeLast('-') },
    { it.substringAfterLast('-').length }, { it })

internal fun newestRelease(releases: JSONArray, preview: Boolean): JSONObject? =
    (0 until releases.length()).map { releases.getJSONObject(it) }.filter {
        !it.getBoolean("draft") && it.getBoolean("prerelease") == preview &&
            it.getString("tag_name").matches(Regex("ratings-[0-9]{8}-[1-9][0-9]*"))
    }.maxWithOrNull(compareBy(versions) { it.getString("tag_name") })

internal class RatingsDelivery(context: Context) {
    val preview = context.resources.getBoolean(R.bool.ratings_preview)
    private val channel = if (preview) "ratings-preview" else "ratings"
    internal val prefs = context.getSharedPreferences(channel, Context.MODE_PRIVATE)
    internal val dir = File(context.filesDir, channel)
    val version get() = prefs.getString("active", null)
    val previous get() = prefs.getString("previous", null)
    val access = GitHubAccess(context)

    private fun verified(file: File) {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            require(db.isDatabaseIntegrityOk)
            db.rawQuery("SELECT kp,tenths,votes FROM imdb LIMIT 1", null).use { require(it.moveToFirst()) }
            db.rawQuery("SELECT kp,thousandths,votes,checked FROM kinopoisk LIMIT 1", null).use { require(it.moveToFirst()) }
        }
    }

    fun rollback(): String {
        val prior = requireNotNull(previous)
        verified(File(dir, "$prior.db"))
        check(prefs.edit().putString("blocked", version).putString("active", prior).remove("previous").commit())
        return "Восстановлена версия $prior"
    }

    private fun asset(release: JSONObject, name: String, token: String, limit: Int): ByteArray {
        val assets = release.getJSONArray("assets")
        val asset = (0 until assets.length()).map { assets.getJSONObject(it) }.single { it.getString("name") == name }
        val size = asset.getInt("size")
        require(size in 1..limit)
        val url = "https://api.github.com/repos/$DATABASE_REPO/releases/assets/" + asset.getLong("id")
        return githubRequest(url, token, asset = true, limit = limit).also { require(it.size == size) }
    }

    private fun download(): String {
        val token = access.token()
        checkRepository(token)
        val releases = JSONArray(githubRequest("https://api.github.com/repos/$DATABASE_REPO/releases?per_page=30",
            token).toString(Charsets.UTF_8))
        val release = newestRelease(releases, preview) ?: return "GitHub подключён. Ожидаем первый релиз."
        val tag = release.getString("tag_name")
        if (tag == prefs.getString("blocked", null)) return "Эта версия отменена. Ожидаем следующий релиз."
        if (version != null && versions.compare(tag, version.orEmpty()) <= 0) {
            val current = File(dir, "$version.db")
            if (current.exists() && runCatching { verified(current) }.isSuccess) return "База актуальна"
            if (previous != null) return rollback()
        }
        val manifest = JSONObject(asset(release, "manifest.json", token, 8192).toString(Charsets.UTF_8))
        val archive = asset(release, "ratings.db.gz", token, 32 * 1024 * 1024)
        verifiedArchive(manifest, tag, archive)
        dir.mkdirs()
        val tmp = File(dir, "incoming.tmp")
        try {
            GZIPInputStream(archive.inputStream()).use { input ->
                tmp.outputStream().use { out ->
                    val buffer = ByteArray(16384)
                    var total = 0
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= 64 * 1024 * 1024)
                        out.write(buffer, 0, n)
                    }
                    out.fd.sync()
                }
            }
            verified(tmp)
            check(tmp.renameTo(File(dir, "$tag.db")))
            val old = version?.takeIf { it != tag }
            check(prefs.edit().putString("previous", old).putString("active", tag).remove("blocked").commit())
            dir.listFiles()?.filter { it.extension == "db" && it.nameWithoutExtension !in listOf(old,tag) }
                ?.forEach { it.delete() }
            return "Установлена версия $tag"
        } finally {
            tmp.delete()
        }
    }

    fun sync(automatic: Boolean = false): String {
        if (!access.connected) return "Подключите GitHub"
        val now = System.currentTimeMillis()
        if (automatic && !preview && now - prefs.getLong("checked", 0L) in 0L until 86_400_000L) return ""
        val result = download()
        prefs.edit().putLong("checked", now).apply()
        return result
    }

    companion object {
        private val mutex = Mutex()
        suspend fun <T> locked(block: suspend () -> T): T =
            withContext(Dispatchers.IO) { mutex.withLock { block() } }
    }
}
