package dev.watchart.tv

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal data class Progress(
    val position: Double, val duration: Double, val season: Int?, val episode: Int?,
    val audio: String, val ended: Boolean = false, val hasNext: Boolean = false
) {
    val fraction get() = (position / duration).toFloat().coerceIn(0f, 1f)
    val complete get() = ended || (duration >= 300 && fraction >= .98f)
    val label get() = listOfNotNull(season?.let { "Сезон $it" }, episode?.let { "Серия $it" }).joinToString("  ·  ")
    val clock get() = formatTime(position)
    val length get() = formatTime(duration)

    fun json() = JSONObject().put("time", position).put("length", duration)
        .put("season", season).put("episode", episode).put("audio", audio).put("ended", ended).put("next", hasNext)

    companion object {
        fun read(data: JSONObject): Progress? {
            val pos = data.optDouble("time")
            val length = data.optDouble("length")
            if (length !in 1.0..86400.0 || pos !in 0.0..length || pos < .25) return null
            return Progress(pos, length, data.optInt("season").takeIf { it in 1..10000 },
                data.optInt("episode").takeIf { it in 1..100000 },
                data.optString("audio").trim().take(80), data.optBoolean("ended"), data.optBoolean("next"))
        }

        private fun formatTime(seconds: Double): String {
            val n = seconds.toInt()
            return if (n >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", n / 3600, n / 60 % 60, n % 60)
                else String.format(Locale.ROOT, "%02d:%02d", n / 60, n % 60)
        }
    }
}

internal data class EpisodeState(val progress: Progress?, val watched: Boolean, val updated: Long = 0)
internal val Progress.episodeId get() = episode?.let { EpisodeId(season ?: 0, it) }

internal data class Watched(
    val film: Film, val progress: Progress?, val updated: Long,
    val episodes: Map<EpisodeId, EpisodeState> = emptyMap(),
    val marked: Boolean = false,
    val hiddenFromContinue: Boolean = false
) {
    val seasons get() = (film.seasons.keys + episodes.keys.map { it.season }).sorted()

    fun numbers(season: Int): List<Int> {
        val known = episodes.keys.filter { it.season == season }.map { it.number }
        val size = film.seasons[season] ?: return known.sorted()
        return (1..size).toList() + known.filter { it > size }.sorted()
    }

    val nextEpisode get() = film.kind == Kind.Series && progress?.complete == true && progress.hasNext
    val unfinished get() = !marked && progress != null && (!progress.complete || nextEpisode)
    val showInContinue get() = unfinished && !hiddenFromContinue
    val status get() = when {
        marked || progress == null -> "Просмотрено"
        nextEpisode -> "Следующая серия"
        progress.complete && film.kind == Kind.Series -> "Серия просмотрена"
        progress.complete -> "Просмотрено"
        else -> progress.clock + "  /  " + progress.length
    }

    fun json() = (progress?.json() ?: JSONObject()).put("marked", marked).put("id", film.id).put("title", film.title)
        .put("kind", film.kind.name).put("year", film.year).put("poster", film.thumb ?: film.poster)
        .put("description", film.description).put("genres", JSONArray(film.genres)).put("trailer", film.trailer)
        .put("tmdbId", film.tmdbId).put("tmdbRating", film.tmdbRating)
        .put("rating", film.rating).put("imdbRating", film.imdbRating)
        .put("hiddenFromContinue", hiddenFromContinue)
        .put("backdrop", film.backdrop).put("updated", updated)
        .put("seasonsInfo", JSONArray().apply {
            film.seasons.forEach { (number, count) ->
                put(JSONObject().put("number", number).put("episodesCount", count))
            }
        })
        .put("episodes", JSONArray().apply {
            episodes.forEach { (key, value) ->
                put(JSONObject().put("season", key.season).put("episode", key.number)
                    .put("updated", value.updated).put("watched", value.watched).put("progress", value.progress?.json()))
            }
        })

    companion object {
        fun read(data: JSONObject): Watched? {
            val id = data.optLong("id").takeIf { it > 0 } ?: return null
            val title = data.optString("title").takeIf { it.isNotBlank() } ?: return null
            val kind = Kind.entries.firstOrNull { it.name == data.optString("kind") && it != Kind.Unknown } ?: return null
            val marked = data.optBoolean("marked")
            val progress = Progress.read(data)
            fun https(key: String) = data.optString(key).takeIf { it.startsWith("https://") }
            fun rating(key: String) = data.optDouble(key).takeIf { it > 0 && it <= 10 }
            val genres = data.optJSONArray("genres")
            val episodes = mutableMapOf<EpisodeId, EpisodeState>()
            if (kind == Kind.Series) {
                // Version 1.9 retained only the latest known episode.
                progress?.episodeId?.let { episodes[it] = EpisodeState(progress, progress.complete, data.optLong("updated")) }
                val list = data.optJSONArray("episodes")
                for (i in 0 until (list?.length() ?: 0)) {
                    val row = list?.optJSONObject(i) ?: continue
                    val key = EpisodeId(row.optInt("season"), row.optInt("episode"))
                    if (key.season !in 0..10000 || key.number !in 1..100000) continue
                    val saved = row.optJSONObject("progress")?.let(Progress::read)
                    episodes[key] = EpisodeState(saved, row.optBoolean("watched", saved?.complete == true),
                        row.optLong("updated", if (progress?.episodeId == key) data.optLong("updated") else 0))
                }
            }
            if (progress == null && !marked && episodes.values.none { it.watched }) return null
            return Watched(Film(id, title, kind, data.optInt("year").takeIf { it > 0 },
                poster = https("poster"), thumb = https("poster"), backdrop = https("backdrop"), seasons = data.seasonSizes(),
                description = data.optString("description").takeIf { it.isNotBlank() }, trailer = https("trailer"),
                genres = genres?.let { list -> List(list.length()) { list.optString(it) } }.orEmpty(),
                tmdbId = data.optLong("tmdbId").takeIf { it > 0 }, tmdbRating = rating("tmdbRating"),
                rating = rating("rating"), imdbRating = rating("imdbRating")), progress, data.optLong("updated"), episodes, marked,
                data.optBoolean("hiddenFromContinue"))
        }
    }
}

// The player owns its bookmarks. This list stores catalog metadata, playback progress and local watch marks.
internal class History {
    var items by mutableStateOf(emptyList<Watched>())
        private set
    var enabled by mutableStateOf(true)
        private set
    val continuing get() = if (enabled) items.filter { it.showInContinue } else emptyList()
    private var notify: ((List<Watched>) -> Unit)? = null
    private var preferences: SharedPreferences? = null
    private var lastWrite = 0L

    fun attach(prefs: SharedPreferences, sync: (List<Watched>) -> Unit) {
        if (preferences != null) return
        preferences = prefs
        enabled = prefs.getBoolean("enabled", true)
        notify = sync
        restore(prefs.getString("recent", null))
        sync(continuing)
    }

    fun enable(value: Boolean) {
        if (enabled == value) return
        enabled = value
        preferences?.edit { putBoolean("enabled", value) }
        notify?.invoke(continuing)
    }

    fun restore(json: String?) {
        val rows = runCatching { JSONArray(json ?: "[]") }.getOrElse { JSONArray() }
        items = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.let(Watched::read) }
            .distinctBy { it.film.id }
    }

    fun record(film: Film, progress: Progress, force: Boolean, now: Long = System.currentTimeMillis()) {
        if (!enabled || film.problem != null) return
        val last = items.firstOrNull()
        if (last?.progress != null && !last.marked && last.film.id == film.id) {
            if (last.progress == progress) return
            if (!force && !last.hiddenFromContinue && now - lastWrite in 0L..4999L && last.progress.episode == progress.episode &&
                last.progress.season == progress.season && !progress.ended && progress.complete == last.progress.complete && progress.hasNext == last.progress.hasNext) return
        }
        lastWrite = now
        val previous = items.find { it.film.id == film.id }
        val episodes = previous?.episodes.orEmpty().toMutableMap()
        if (film.kind == Kind.Series) progress.episodeId?.let { key ->
            episodes[key] = EpisodeState(progress, progress.complete || episodes[key]?.watched == true, now)
        }
        val title = film.copy(seasons = film.seasons.ifEmpty { previous?.film?.seasons.orEmpty() })
        items = listOf(Watched(title, progress, now, episodes)) + items.filterNot { it.film.id == film.id }
        persist()
    }

    fun toggleWatched(film: Film) {
        val id = film.id ?: return
        if (!enabled || film.problem != null) return
        val previous = items.find { it.film.id == id }
        when {
            previous == null -> items = listOf(Watched(film, null, System.currentTimeMillis(), marked = true)) + items
            previous.marked && previous.progress == null && previous.episodes.isEmpty() -> return remove(id)
            else -> items = items.map { if (it == previous) it.copy(marked = !it.marked) else it }
        }
        persist()
    }

    fun cacheDetails(film: Film) {
        if (!enabled) return
        val item = items.find { it.film.id == film.id } ?: return
        if (item.film != film) replace(item.copy(film = film))
    }

    private fun replace(updated: Watched) {
        items = items.map { if (it.film.id == updated.film.id) updated else it }
        preferences?.edit { putString("recent", encode()) }
    }

    fun hideFromContinue(id: Long) {
        items = items.map { if (it.film.id == id) it.copy(hiddenFromContinue = true) else it }
        persist()
    }

    fun removeEntry(entry: HistoryEntry) {
        val id = requireNotNull(entry.title.film.id)
        val key = entry.episodeId ?: return remove(id)
        val title = items.find { it.film.id == id } ?: return
        if (key !in title.episodes) return
        val remaining = title.episodes - key
        val updated = if (title.progress?.episodeId == key) {
            // The top-level bookmark is restored as an episode when reading older records.
            val latest = remaining.values.filter { it.progress != null }.maxByOrNull { it.updated }
            if (latest == null && remaining.values.none { it.watched } && !title.marked) return remove(id)
            title.copy(episodes = remaining, progress = latest?.progress,
                updated = latest?.updated ?: remaining.values.maxOfOrNull { it.updated } ?: title.updated)
        } else title.copy(episodes = remaining)
        items = items.map { if (it.film.id == id) updated else it }.sortedByDescending { it.updated }
        persist()
    }

    fun remove(id: Long) {
        items = items.filterNot { it.film.id == id }
        persist()
    }

    fun clear() {
        items = emptyList()
        persist()
    }

    fun encode() = JSONArray().also { rows -> items.forEach { rows.put(it.json()) } }.toString()

    private fun persist() {
        preferences?.edit { putString("recent", encode()) }
        notify?.invoke(continuing)
    }
}

internal data class PreviewCard(val key: String, val item: Watched, val weight: Int, val oldId: Long?)
internal data class PreviewPlan(val cards: List<PreviewCard>, val remove: List<Long>)

internal fun previewPlan(items: List<Watched>, old: List<Pair<Long,String?>>): PreviewPlan {
    val remaining = old.associate { it.first to it.second }.toMutableMap()
    val ids = old.associate { it.second to it.first }
    val entries = items.filter { it.showInContinue }.distinctBy { it.film.id }
    val cards = entries.mapIndexed { index, item ->
        val key = "watchart.resume.${item.film.id}"
        val id = ids[key]
        if (id != null) remaining.remove(id)
        PreviewCard(key, item, entries.size - index, id)
    }
    return PreviewPlan(cards, remaining.keys.toList())
}

internal data class HistoryEntry(val title: Watched, val position: Progress?, val done: Boolean, val time: Long) {
    val episodeId get() = position?.episodeId?.takeIf { title.film.kind == Kind.Series }
    val key get() = "${title.film.id}/${position?.season}/${position?.episode}"
}

internal fun historyEntries(items: List<Watched>): List<HistoryEntry> = items.flatMap { title ->
    val episodes = title.episodes.values.mapNotNull { state ->
        state.progress?.let { HistoryEntry(title, it, title.marked || state.watched || it.complete, state.updated) }
    }
    episodes.ifEmpty { listOf(HistoryEntry(title, title.progress, title.marked || title.progress == null || title.progress.complete, title.updated)) }
}.sortedWith(compareByDescending<HistoryEntry> { it.time }.thenByDescending { it.position == it.title.progress })
