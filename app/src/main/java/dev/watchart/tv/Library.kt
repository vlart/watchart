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

data class Card(val film: Film, val loading: Boolean, val error: String? = null)
data class Page(val title: String, val url: String, val autoFullscreen: Boolean = false, val artwork: String? = null,
    val series: Boolean = false, val resume: Boolean = true,
    val targetSeason: Int? = null, val targetEpisode: Int? = null)

class Library : ViewModel() {
    internal val history = History()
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
        val valid = (film.id ?: 0L) > 0
        selectedEpisode = null
        card = Card(film, valid)
        if (!valid) return
        job = viewModelScope.launch {
            try {
                card = Card(catalog.details(film), false)
            } catch (e: IOException) {
                card = Card(film, false, e.explain())
            }
        }
    }

    internal fun resumePreview(film: Film, resume: Boolean) {
        card = Card(film, false)
        watch(resume)
    }

    fun watch(resume: Boolean = true) {
        val selected = card ?: return
        if (!selected.loading) selected.film.watchUrl?.let {
            page = Page(selected.film.title, it, autoFullscreen = true,
                artwork = selected.film.backdrop ?: selected.film.poster, series = selected.film.kind == Kind.Series, resume = resume)
        }
    }

    internal fun playEpisode(key: EpisodeId) {
        val film = card?.film ?: return
        if (film.kind != Kind.Series || key.number <= 0) return
        selectedEpisode = key
        page = Page(film.title, film.watchUrl ?: return, true, film.backdrop ?: film.poster,
            series = true, resume = false, targetSeason = key.season, targetEpisode = key.number)
    }

    fun trailer() {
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
