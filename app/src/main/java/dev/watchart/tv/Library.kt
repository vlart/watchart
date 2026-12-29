package dev.watchart.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface Results {
    data object Home : Results
    data object Loading : Results
    data class Matches(val films: List<Film>) : Results
    data class Error(val message: String) : Results
}

data class Card(val film: Film, val loading: Boolean, val error: String? = null, val resolving: Boolean = false)
data class Page(val title: String, val url: String, val autoFullscreen: Boolean = false, val artwork: String? = null,
    val series: Boolean = false, val resume: Boolean = true,
    val targetSeason: Int? = null, val targetEpisode: Int? = null, val player: WebPlayer? = null) {
    internal var startup: StartupTrace? = null
}

class Library(private val source: PlaybackSource = installedPlugin) : ViewModel() {
    internal val history = History()
    internal var newTrace: (() -> StartupTrace)? = null
    internal var localId: (suspend (Film) -> Long?)? = null
    internal var localTmdbId: (suspend (Film) -> Long?)? = null
    private var cachedMatch = false
    private var indexed = false
    internal var matches: SourceMatches? = null
    var pluginEnabled by mutableStateOf(true)
        private set

    fun enablePlugin(enabled: Boolean, preserveCatalog: Boolean = false) {
        if (pluginEnabled == enabled) return
        pluginEnabled = enabled
        if (!preserveCatalog) resetCatalog()
        if (!enabled) {
            if (card != null) job?.cancel()
            page = null
            seasonsOpen = false
            card = null
        }
    }

    var restoreTrending = false
    var trending by mutableStateOf<Results>(Results.Home)
        private set
    private var trendingJob: Job? = null

    fun resetCatalog() {
        job?.cancel()
        trendingJob?.cancel()
        restoreTrending = false
        trending = Results.Home
        results = Results.Home
        index = 0
    }

    fun loadTrending(catalog: MediaCatalog) {
        if (trending != Results.Home) return
        trending = Results.Loading
        trendingJob = viewModelScope.launch {
            trending = try {
                Results.Matches(catalog.trending())
            } catch (e: IOException) {
                Results.Error(e.explain())
            }
        }
    }

    var historyOpen by mutableStateOf(false)
    var historyKey: String? = null
    var seasonsOpen by mutableStateOf(false)
    var returnToSeasons = false
    internal var selectedEpisode: EpisodeId? = null
    var returnToHistoryButton = false
    var recentId: Long? = null
    var query by mutableStateOf("")
    var results by mutableStateOf<Results>(Results.Home)
        private set
    var card by mutableStateOf<Card?>(null)
        private set
    var page by mutableStateOf<Page?>(null)
        private set
    var settings by mutableStateOf(false)
    var index by mutableStateOf(0)
    private var job: Job? = null

    private fun IOException.explain() =
        (this as? CatalogFailure)?.reason ?: "Нет связи с каталогом. Проверьте интернет и повторите поиск"

    fun search(catalog: Catalog) {
        if (!pluginEnabled && catalog !is MediaCatalog) return
        query = query.trim()
        job?.cancel()
        index = 0
        if (query.isEmpty()) {
            results = Results.Error("Введите название фильма или сериала")
            return
        }
        recentId = null
        results = Results.Loading
        job = viewModelScope.launch {
            try {
                results = Results.Matches(catalog.search(query))
            } catch (e: IOException) {
                results = Results.Error(e.explain())
            }
        }
    }

    fun select(film: Film, catalog: Catalog) {
        job?.cancel()
        val valid = if (catalog is MediaCatalog) film.tmdbId != null
            else pluginEnabled && (film.id ?: 0L) > 0
        selectedEpisode = null
        val selected = if (catalog is MediaCatalog && pluginEnabled) matches?.restore(film) ?: film else film
        indexed = false
        cachedMatch = catalog is MediaCatalog && film.id == null && selected.id != null
        card = Card(selected, valid)
        if (!valid) return
        job = viewModelScope.launch {
            val resolved = if (catalog is MediaCatalog && pluginEnabled) localMatch(selected) else selected
            if (resolved !== selected) card = Card(resolved, true)
            try {
                card = Card(catalog.details(resolved), false)
            } catch (e: IOException) {
                card = Card(resolved, false, e.explain())
            }
        }
    }

    private suspend fun localMatch(film: Film): Film {
        if (film.id != null || film.kind == Kind.Unknown || (film.tmdbId ?: 0) <= 0) return film
        val id = localId?.invoke(film)?.takeIf { it > 0 } ?: return film
        indexed = true
        return film.copy(id = id)
    }

    internal fun watchFromCard(catalog: Catalog?, resume: Boolean) {
        val current = card ?: return
        if (!pluginEnabled || current.resolving) return
        val trace = newTrace?.invoke()
        trace?.mark(if (resume) "watch" else "start_over")
        trace?.mark(when {
            current.film.id == null -> "lookup"
            indexed -> "index_hit"
            cachedMatch -> "cache_hit"
            else -> "known_id"
        })
        withSource(catalog, trace) {
            trace?.mark("source_ready")
            play(resume, null, trace)
        }
    }

    internal fun withSource(catalog: Catalog?, trace: StartupTrace? = null, action: () -> Unit) {
        val current = card ?: return
        val film = current.film
        if (!pluginEnabled || current.resolving) return
        // A quick OK must not be lost while TMDB is still fetching genres.
        if (current.loading && film.tmdbId != null) {
            job?.cancel()
            card = current.copy(loading = false)
        }
        if (film.problem == null) {
            action()
            return
        }
        if (film.tmdbId == null || film.id != null) return
        if (film.year == null && !current.loading) {
            trace?.mark("missing_year")
            card = Card(film, false, "Без года выпуска нельзя точно определить источник")
            return
        }
        card = Card(film, false, resolving = true)
        job = viewModelScope.launch {
            // OK may have cancelled the pending index lookup along with TMDB details.
            if (current.loading) {
                val resolved = localMatch(film)
                if (resolved.problem == null) {
                    trace?.mark("index_hit")
                    card = Card(resolved, false)
                    action()
                    return@launch
                }
            }
            if (catalog == null || film.year == null) {
                card = Card(film, false, "Для поиска нужны год выпуска и ключ ПоискКино")
                return@launch
            }
            trace?.mark("fallback")
            val match = try {
                film.findSource(catalog, useOriginal = localId != null)
            } catch (e: IOException) {
                trace?.mark("lookup_error")
                card = Card(film, false, e.explain())
                return@launch
            }
            if (match == null) {
                trace?.mark("no_match")
                card = Card(film, false, "Точное совпадение в источнике не найдено")
                return@launch
            }
            matches?.save(match)
            card = Card(match, false)
            action()
        }
    }

    internal var refreshingHistory by mutableStateOf(false)
        private set

    internal fun selectHistory(film: Film, episode: EpisodeId? = null, media: MediaCatalog? = null) {
        job?.cancel()
        indexed = false
        cachedMatch = false
        selectedEpisode = episode
        card = Card(film, false)
        refreshingHistory = false
        if (media == null || film.kind != Kind.Series && film.description != null) return
        refreshingHistory = true
        job = viewModelScope.launch {
            try {
                val id = film.tmdbId ?: localTmdbId?.invoke(film) ?: return@launch
                val updated = media.details(film.copy(tmdbId = id))
                history.cacheDetails(updated)
                card = Card(updated, false)
            } catch (_: IOException) {
                // Keep the local card and saved episodes available offline.
            } finally {
                refreshingHistory = false
            }
        }
    }

    internal fun resumePreview(film: Film, resume: Boolean) {
        if (!pluginEnabled) return
        selectHistory(film)
        watch(resume)
    }

    fun watch(resume: Boolean = true) = play(resume, null, newTrace?.invoke()?.apply { mark("direct") })

    internal fun playEpisode(key: EpisodeId) = play(false, key, newTrace?.invoke()?.apply { mark("episode") })

    private fun play(resume: Boolean, episode: EpisodeId?, trace: StartupTrace?) {
        val selected = card ?: return
        val film = selected.film
        if (!pluginEnabled || selected.loading || film.problem != null) return
        if (episode != null && (film.kind != Kind.Series || episode.number <= 0)) return
        val target = source.resolve(film, episode)
        if (target == null) {
            trace?.mark("no_target")
            card = selected.copy(error = "Источник просмотра недоступен")
            return
        }
        if (episode != null) selectedEpisode = episode
        trace?.mark(if (film.kind == Kind.Series) "series_target" else "movie_target")
        page = Page(film.title, target.url, autoFullscreen = target.player != null,
            artwork = film.backdrop ?: film.poster, series = film.kind == Kind.Series, resume = resume,
            targetSeason = episode?.season, targetEpisode = episode?.number, player = target.player).also { it.startup = trace }
    }

    fun trailer() {
        if (!pluginEnabled) return
        val film = card?.film ?: return
        film.trailer?.let { page = Page("Трейлер · " + film.title, it) }
    }

    fun back() {
        when {
            page != null -> page = null
            settings -> settings = false
            seasonsOpen -> {
                seasonsOpen = false
                returnToSeasons = true
            }
            card != null -> {
                job?.cancel()
                card = null
            }
            historyOpen -> {
                historyOpen = false
                returnToHistoryButton = true
            }
            else -> {
                job?.cancel()
                results = Results.Home
                index = 0
                query = ""
            }
        }
    }
}
