package dev.watchart.tv

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.util.Log
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Each app opens its own private copy so the file can be replaced between lookups. */
internal class MediaIdResolver(private val app: Context) {
    suspend fun lookup(film: Film) = lookup(film, reverse = false)
    suspend fun tmdbId(film: Film) = lookup(film, reverse = true)

    private suspend fun lookup(film: Film, reverse: Boolean): Long? = withContext(Dispatchers.IO) {
        val id = (if (reverse) film.id else film.tmdbId)?.takeIf { it > 0 } ?: return@withContext null
        val kind = when (film.kind) {
            Kind.Movie -> "0"
            Kind.Series -> "1"
            Kind.Unknown -> return@withContext null
        }
        val start = System.nanoTime()
        val result = try {
            read(database(), kind, id, reverse)
        } catch (e: IOException) {
            Log.w("WatchArtResolver", "Index unavailable")
            null
        } catch (e: SQLiteException) {
            Log.w("WatchArtResolver", "Cannot read index")
            null
        }
        val event = (if (reverse) "reverse_" else "") + if (result == null) "miss" else "hit"
        Log.i("WatchArtResolver", "$event ms=${(System.nanoTime() - start) / 1_000_000}")
        result
    }

    @Synchronized
    private fun database(): File {
        val file = File(app.filesDir, "media.db")
        if (!file.exists()) {
            val temp = File(app.filesDir, "media.seed")
            try {
                // Android Gradle unpacks .gz assets during merge.
                app.assets.open("media.db").use { input ->
                    temp.outputStream().use { input.copyTo(it) }
                }
                if (!file.exists() && !temp.renameTo(file)) throw IOException("Index installation failed")
            } finally {
                temp.delete()
            }
        }
        return file
    }

    companion object {
        fun read(file: File, kind: String, id: Long, reverse: Boolean = false): Long? =
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val sql = if (reverse) "SELECT tmdb FROM ids WHERE kind=? AND kp=? LIMIT 2"
                    else "SELECT kp FROM ids WHERE kind=? AND tmdb=?"
                db.rawQuery(sql, arrayOf(kind, id.toString())).use {
                    if (it.count == 1 && it.moveToFirst()) it.getLong(0).takeIf { value -> value > 0 } else null
                }
            }
    }
}
