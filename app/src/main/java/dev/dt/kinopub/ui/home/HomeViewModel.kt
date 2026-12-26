package dev.dt.kinopub.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.dt.kinopub.data.HomeData
import dev.dt.kinopub.data.Repository
import dev.dt.kinopub.data.withoutTitles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class HomeState(
    val data: HomeData? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val message: String? = null,   // short confirmation after an action
    /** «Лучшее за 2 года»: which batch of the pool is on screen (↻ bumps it, wraps). */
    val goodBatch: Int = 0,
    /** Films removed with «Убрать из списка» (persisted). Cards removed since the last load / ↻ stay, badged. */
    val goodHidden: Set<Long> = emptySet(),
    /** [goodHidden] as of the last Home load / ↻: these are left out of the row. */
    val goodGone: Set<Long> = emptySet(),
    /** Just marked watched ([Repository.gone]): off the rows at once. */
    val gone: Set<Long> = emptySet(),
) {
    /** [data] as shown: without the titles just marked watched. */
    val shown: HomeData? = data?.withoutTitles(gone)
    /** The «Лучшее за 2 года» cards on screen now. */
    val goodShown: List<dev.dt.kinopub.data.api.Item>
        get() = dev.dt.kinopub.data.goodBatch(shown?.goodRecent.orEmpty().filter { it.id !in goodGone }, goodBatch)
    /** More than one batch: the row ends with ↻. */
    val goodHasMore: Boolean
        get() = shown?.goodRecent.orEmpty().count { it.id !in goodGone } > dev.dt.kinopub.data.RecsState.PER_ROW
}

class HomeViewModel(
    private val repo: Repository,
    private val watchNext: dev.dt.kinopub.system.WatchNext? = null,
) : ViewModel() {
    // Start from the on-disk copy of the last Home: instant launch, fresh data replaces it.
    /** Key of the last focused card ("c:<id>", "w:<id>", "<row>:<id>"), to restore on return. */
    var lastFocusKey: String? = null

    private val _state = MutableStateFlow(HomeState(data = repo.cachedHome(), gone = repo.gone.value))
    val state: StateFlow<HomeState> = _state

    init {
        viewModelScope.launch { repo.gone.collect { g -> _state.value = _state.value.copy(gone = g) } }
        viewModelScope.launch {
            val h = runCatching { repo.goodHidden() }.getOrDefault(emptySet())
            _state.value = _state.value.copy(goodHidden = h, goodGone = h)
        }
    }

    /** ↻ at the end of «Лучшее за 2 года»: the next batch; removed cards leave now. */
    fun nextGoodBatch() {
        _state.value = _state.value.copy(goodBatch = _state.value.goodBatch + 1, goodGone = _state.value.goodHidden)
    }

    /** A short toast (e.g. the result of «Проверить обновление»). */
    fun flash(msg: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(message = msg)
            kotlinx.coroutines.delay(3_000)
            if (_state.value.message == msg) _state.value = _state.value.copy(message = null)
        }
    }

    /** «Убрать из списка» / «Вернуть в список»: the card stays, badged, until the next load / ↻. */
    fun setGoodHidden(id: Long, hidden: Boolean) {
        val cur = _state.value.goodHidden
        _state.value = _state.value.copy(goodHidden = if (hidden) cur + id else cur - id)
        viewModelScope.launch { runCatching { repo.setGoodHidden(id, hidden) } }
    }

    private var goodJob: kotlinx.coroutines.Job? = null

    /** The pool loads apart from Home (up to 40 kino.pub pages + watched checks) and lands when ready. */
    private fun refreshGood() {
        if (goodJob?.isActive == true) return
        goodJob = viewModelScope.launch {
            val pool = runCatching { repo.refreshGoodPool() }.getOrNull() ?: return@launch
            val d = _state.value.data ?: return@launch
            if (d.goodRecent != pool) _state.value = _state.value.copy(data = d.copy(goodRecent = pool))
        }
    }

    /** Called every time Home becomes visible: progress changes after each playback. */
    fun refresh() {
        // Synchronous, so the screen never treats cached data as fresh. The cards on screen move to
        // the positions saved here at once: the reload can take a minute while kino.watch struggles.
        _state.value = _state.value.let { s -> s.copy(loading = true, data = s.data?.let { runCatching { repo.withLocalPositions(it) }.getOrDefault(it) }) }
        refreshGood()
        viewModelScope.launch {
            launch { if (runCatching { repo.refreshArchive() }.getOrDefault(false)) refreshKeepingMessage() }
            _state.value = runCatching { repo.home() }.fold(
                { s -> _state.value.let { HomeState(s, loading = false, goodBatch = it.goodBatch, goodHidden = it.goodHidden, goodGone = it.goodHidden, gone = repo.gone.value) } },
                { _state.value.copy(loading = false, error = it.message) },
            )
            classifyNewTitles()
            _state.value.data?.let { d ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { watchNext?.sync(d.continueWatching) }
            }
        }
    }

    /** First sighting of a title: look up its genres once, then move kids' titles to their row. */
    private suspend fun classifyNewTitles() {
        val d = _state.value.data ?: return
        val unknown = runCatching { repo.unclassified(d.continueWatching) }.getOrDefault(emptyList())
        if (unknown.isEmpty()) return
        val kids = runCatching { repo.classifyKids(unknown) }.getOrDefault(emptySet())
        if (kids.isEmpty()) return
        val cur = _state.value.data ?: return
        _state.value = _state.value.copy(
            data = cur.copy(continueWatching = cur.continueWatching.map { if (it.itemId in kids) it.copy(isKids = true) else it }),
        )
    }

    // ---------- actions: write to kino.pub, confirm, reload ----------

    private fun act(done: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            val msg = runCatching { block() }.fold({ done }, { "Не получилось: ${it.message}" })
            _state.value = _state.value.copy(message = msg)
            refreshKeepingMessage()
            kotlinx.coroutines.delay(2_500)
            _state.value = _state.value.copy(message = null)
        }
    }

    private suspend fun refreshKeepingMessage() {
        runCatching { repo.home() }.onSuccess { _state.value = _state.value.copy(data = it, loading = false) }
    }

    fun setEpisodeWatched(id: Long, season: Int?, episode: Int) =
        act("Отмечено просмотренным") { repo.setEpisodeWatched(id, season, episode, true) }

    /** The card leaves on the press. [onDone] gets the item after a successful write (Home then offers an IMDb rating). */
    fun markItemWatched(id: Long, onDone: (dev.dt.kinopub.data.api.Item) -> Unit = {}) =
        act("Отмечено просмотренным") { onDone(repo.markItemWatched(id)) }

    fun removeFromContinue(id: Long) = act("Убрано из «Продолжить»") { repo.removeFromContinue(id) }

    fun setWishlisted(id: Long, on: Boolean) =
        act(if (on) "Добавлено в вишлист" else "Убрано из вишлиста") { repo.setWishlisted(id, on) }

    /** «Убрать из «X»» on a card of another bookmark folder's row. */
    fun removeFromList(id: Long, folder: Long, title: String) =
        act("Убрано из «$title»") { repo.removeFromFolder(id, folder) }

    /** List picker: add to / remove from one folder. */
    fun setInList(id: Long, folder: Long, title: String, on: Boolean) =
        act(if (on) "Добавлено в «$title»" else "Убрано из «$title»") { repo.setInList(id, folder, on) }

    /** Loads every folder with this title's membership for «Списки…»; a failure shows a message. */
    fun lists(id: Long, onReady: (List<dev.dt.kinopub.data.ListState>) -> Unit) {
        viewModelScope.launch {
            runCatching { repo.listsFor(id) }.fold(onReady) { e ->
                _state.value = _state.value.copy(message = "Не получилось: ${e.message}")
                kotlinx.coroutines.delay(2_500)
                _state.value = _state.value.copy(message = null)
            }
        }
    }

    fun setWatching(id: Long) = act("Добавлено в «Продолжить»") { repo.setWatching(repo.item(id), true) }

    private val dwell = mutableMapOf<Long, kotlinx.coroutines.Job>()

    /** A wishlist item counts as seen after its card held focus for a moment, not on fly-by. */
    fun onWishlistFocus(id: Long) {
        val d = _state.value.data ?: return
        if (d.wishlist.none { it.item.id == id && it.isNew }) return
        dwell[id]?.cancel()
        dwell[id] = viewModelScope.launch {
            kotlinx.coroutines.delay(1_500)
            repo.markWishlistSeen(listOf(id))
            // Badge stays until the next refresh so the row does not jump under the cursor.
        }
    }

    fun onWishlistBlur(id: Long) {
        dwell.remove(id)?.cancel()
    }
}
