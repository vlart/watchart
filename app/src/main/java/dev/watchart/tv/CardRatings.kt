package dev.watchart.tv

import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.compose.runtime.*
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Score(val value: Double, val votes: Long? = null) {
    fun label(compact: Boolean = false): String {
        val count = when {
            compact || votes == null -> ""
            votes >= 1_000_000 -> String.format(Locale.US, " · %.1f млн", votes / 1e6)
            votes >= 1000 -> " · ${votes / 1000} тыс."
            else -> " · $votes"
        }
        return String.format(Locale.US, "%.1f", value) + count
    }
}

internal data class CardRatings(val kp: Score? = null, val imdb: Score? = null) {
    fun forFilm(film: Film) = CardRatings(kp ?: film.rating?.let { Score(it) },
        imdb ?: film.imdbRating?.let { Score(it) })
}

internal fun readRatings(file: File, id: Long): CardRatings = try {
    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        val sql = """SELECT k.thousandths,k.votes,i.tenths,i.votes FROM (SELECT ? AS kp) t
            LEFT JOIN kinopoisk k ON k.kp=t.kp LEFT JOIN imdb i ON i.kp=t.kp"""
        db.rawQuery(sql, arrayOf(id.toString())).use { row ->
            row.moveToFirst()
            fun score(col: Int, scale: Double): Score? {
                val value = row.getLong(col) / scale
                val votes = row.getLong(col + 1)
                return if (value > 0 && value <= 10 && votes > 0) Score(value, votes) else null
            }
            CardRatings(score(0, 1000.0), score(2, 10.0))
        }
    }
} catch (_: SQLiteException) {
    CardRatings()
}

@Composable
internal fun RatingsDelivery.activeRatingsFile(): File? {
    val delivery = this
    var version by remember(delivery) { mutableStateOf(delivery.version) }
    DisposableEffect(delivery) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "active") version = delivery.version
        }
        delivery.prefs.registerOnSharedPreferenceChangeListener(listener)
        version = delivery.version
        onDispose { delivery.prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return version?.let { File(dir, "$it.db") }
}

@Composable
internal fun cardRatings(film: Film, model: Library, file: File?, poster: Boolean = false): CardRatings {
    val selected = remember(film, poster, model.pluginEnabled) {
        if (poster && film.id == null && model.pluginEnabled) model.matches?.restore(film) ?: film else film
    }
    if (file == null) return CardRatings().forFilm(selected)
    val lookup = selected.id == null && (poster || !model.pluginEnabled)
    val ratings = key(file, selected.id, selected.tmdbId, selected.kind, lookup) {
        produceState(CardRatings()) {
            val id = selected.id ?: if (lookup) model.localId?.invoke(selected) else null
            if (id != null && id > 0) value = withContext(Dispatchers.IO) {
                readRatings(file, id)
            }
        }.value
    }
    return ratings.forFilm(selected)
}
