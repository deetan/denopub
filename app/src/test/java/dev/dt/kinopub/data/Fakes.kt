package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.BookmarkFolder
import dev.dt.kinopub.data.api.HistoryEntry
import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.ItemsResponse
import dev.dt.kinopub.data.api.KinopubService
import dev.dt.kinopub.data.api.WatchingInfo
import dev.dt.kinopub.data.api.WatchingMovie
import dev.dt.kinopub.data.api.WatchingSeason
import dev.dt.kinopub.data.api.WatchingSerial
import dev.dt.kinopub.data.api.WatchingVideo
import dev.dt.kinopub.data.prefs.RepoPrefs
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

const val DAY_MS = 24L * 3600 * 1000
/** "Now" for every test: a fixed instant, so the 30- and 120-day windows are exact. */
const val NOW_MS = 1_765_000_000_000L
const val WISHLIST_FOLDER = 77L

/** In-memory kino.pub. Only what Repository calls; every call can be made to fail. */
class FakeKinopub : KinopubService {
    val items = ConcurrentHashMap<Long, Item>()
    val watchingInfo = ConcurrentHashMap<Long, WatchingInfo>()
    var serials: List<WatchingSerial> = emptyList()
    var movies: List<WatchingMovie> = emptyList()
    var historyPages: Map<Int, List<HistoryEntry>> = emptyMap()
    var fresh: List<Item> = emptyList()
    var hot: List<Item> = emptyList()
    /** Folder → bookmarked item ids. kino.pub can hold the same item twice (R4). */
    val bookmarks = ConcurrentHashMap<Long, MutableList<Long>>().apply { put(WISHLIST_FOLDER, mutableListOf()) }
    /** The account's folders, in kino.pub's order. */
    var folders: List<BookmarkFolder> = listOf(BookmarkFolder(WISHLIST_FOLDER, "Wishlist"))
    /** `GET items` catalogue (served in pages of `perpage`) and the queries made to it. */
    var catalog: List<Item> = emptyList()
    /** kino.pub rejects `conditions[]` with an error. */
    @Volatile var conditionsRefused = false
    /** /watching fails for just these ids (kino.pub 502 to most checks). */
    @Volatile var watchingFailIds: Set<Long> = emptySet()
    val itemsQueries = java.util.Collections.synchronizedList(mutableListOf<String>())

    /** Sleeping Chromecast: no network, every call throws. */
    @Volatile var offline = false
    /** Only `/watching?id=` fails (the per-candidate checks). */
    @Volatile var watchingFails = false

    val watchingCalls = AtomicInteger()
    val removeCalls = AtomicInteger()

    private fun net() { if (offline) throw IOException("Unable to resolve host kino.watch") }

    override suspend fun item(id: Long): Item { net(); return items[id] ?: throw IOException("404 item $id") }
    override suspend fun fresh(type: String, page: Int) = run { net(); ItemsResponse(fresh) }
    override suspend fun hot(type: String) = run { net(); ItemsResponse(hot) }
    override suspend fun search(q: String) = run { net(); ItemsResponse(emptyList()) }
    override suspend fun items(type: String, year: String?, condition: String?, sort: String?, page: Int, perpage: Int): ItemsResponse {
        net()
        itemsQueries += "type=$type year=$year cond=$condition sort=$sort page=$page perpage=$perpage"
        if (conditionsRefused && condition != null) throw IOException("400 bad conditions")
        val pages = (catalog.size + perpage - 1) / perpage
        return ItemsResponse(catalog.drop((page - 1) * perpage).take(perpage), dev.dt.kinopub.data.api.Pagination(total = pages, current = page, perpage = perpage))
    }

    override suspend fun watchingSerials(): List<WatchingSerial> { net(); return serials }
    override suspend fun watchingMovies(): List<WatchingMovie> { net(); return movies }
    override suspend fun watching(id: Long): WatchingInfo {
        net()
        watchingCalls.incrementAndGet()
        if (watchingFails || id in watchingFailIds) throw IOException("timeout")
        return watchingInfo[id] ?: WatchingInfo(id = id)
    }
    override suspend fun history(page: Int): List<HistoryEntry> { net(); return historyPages[page].orEmpty() }
    /** Only progress writes fail (kino.watch 502 / timeout on marktime and toggle). */
    @Volatile var markTimeFails = false
    /** Accepted progress writes: "id s<season>e<video> t=<sec>" or "... watched". */
    val marks = java.util.Collections.synchronizedList(mutableListOf<String>())
    override suspend fun markTime(id: Long, video: Int, timeSec: Int, season: Int?) {
        net(); if (markTimeFails) throw IOException("HTTP 502 on marktime")
        marks += "$id s${season ?: 0}e$video t=$timeSec"
    }
    /** Runs while a watched toggle is on its way. */
    var onSetWatched: () -> Unit = {}
    override suspend fun setWatched(id: Long, watched: Boolean, season: Int?, video: Int?) {
        onSetWatched()
        net(); if (markTimeFails) throw IOException("HTTP 502 on toggle")
        marks += "$id s${season ?: 0}e$video ${if (watched) "watched" else "unwatched"}"
    }
    val toggleCalls = AtomicInteger()
    /** Like kino.pub: flips the item's flag and moves the serial between the two /watching/serials lists. */
    override suspend fun toggleWatchlist(id: Long): Boolean {
        net(); toggleCalls.incrementAndGet()
        val it = items[id] ?: return true
        val on = it.inWatchlist != true
        items[id] = it.copy(inWatchlist = on)
        serials = serials.filter { s -> s.id != id } + if (on) listOf(WatchingSerial(id, it.title, it.type, subscribed = true)) else emptyList()
        return on
    }
    override suspend fun clearHistory(itemId: Long) = net()

    override suspend fun bookmarkFolders(): List<BookmarkFolder> { net(); return folders }
    override suspend fun bookmarkItems(folder: Long, page: Int): ItemsResponse {
        net()
        return ItemsResponse(bookmarks[folder].orEmpty().toList().map { items.getValue(it) })
    }
    override suspend fun createBookmarkFolder(title: String): BookmarkFolder? { net(); return null }
    override suspend fun itemFolders(item: Long): List<BookmarkFolder> {
        net()
        return bookmarks.filterValues { item in it }.keys.map { id -> folders.firstOrNull { it.id == id } ?: BookmarkFolder(id, "?") }
    }
    /** Like kino.pub with a duplicate: one call removes one copy. */
    override suspend fun removeBookmark(item: Long, folder: Long) {
        net(); removeCalls.incrementAndGet(); bookmarks[folder]?.remove(item)
    }
    override suspend fun addBookmark(item: Long, folder: Long) { net(); bookmarks.getOrPut(folder) { mutableListOf() } += item }
}

class FakePrefs : RepoPrefs {
    val started = ConcurrentHashMap<Long, Long>()
    val played = ConcurrentHashMap<Long, Long>()
    val kids = ConcurrentHashMap<Long, Boolean>()
    val seen = ConcurrentHashMap.newKeySet<Long>()
    override suspend fun startedAt(): Map<Long, Long> = HashMap(started)
    override suspend fun playedAt(): Map<Long, Long> = HashMap(played)
    override suspend fun markStarted(id: Long, on: Boolean) { if (on) started[id] = NOW_MS else started.remove(id) }
    override suspend fun markPlayed(id: Long, on: Boolean) { if (on) played[id] = NOW_MS else played.remove(id) }
    val removed = ConcurrentHashMap<Long, Long>()
    override suspend fun removedAt(): Map<Long, Long> = HashMap(removed)
    override suspend fun markRemoved(id: Long) { removed[id] = NOW_MS }
    override suspend fun kidsFlags(): Map<Long, Boolean> = HashMap(kids)
    override suspend fun saveKidsFlags(flags: Map<Long, Boolean>) { kids.putAll(flags) }
    override suspend fun seenWishlistIds(): Set<Long> = seen.toSet()
    override suspend fun markWishlistSeen(ids: Collection<Long>) { seen.addAll(ids) }
    val hidden = ConcurrentHashMap.newKeySet<Long>()
    override suspend fun goodHidden(): Set<Long> = hidden.toSet()
    override suspend fun setGoodHidden(id: Long, hidden: Boolean) { if (hidden) this.hidden += id else this.hidden -= id }
}

// ---------- builders ----------

fun movieItem(id: Long, title: String = "Movie $id") = Item(id = id, title = title, type = "movie")
fun serialItem(id: Long, title: String = "Serial $id") = Item(id = id, title = title, type = "serial")

/** One-part movie progress: status -1 untouched, 0 in progress, 1 watched. */
fun moviePart(status: Int = -1, time: Int = 0, updatedSec: Long? = null) =
    WatchingInfo(videos = listOf(WatchingVideo(id = 1, number = 1, time = time, duration = 6000, status = status, updated = updatedSec)))

/** One-season serial; each pair is (status, time) per episode. */
fun serialSeason(vararg eps: Pair<Int, Int>, updatedSec: Long? = null) = WatchingInfo(
    seasons = listOf(WatchingSeason(number = 1, episodes = eps.mapIndexed { i, (st, t) ->
        WatchingVideo(id = i + 1L, number = i + 1, time = t, duration = 2400, status = st, updated = updatedSec)
    })),
)

fun history(item: Item, lastSeenMs: Long) = HistoryEntry(lastSeen = lastSeenMs / 1000, item = item)

fun FakeKinopub.addMovieInProgress(id: Long, title: String = "Movie $id", updatedMs: Long? = null) {
    val it = movieItem(id, title)
    items[id] = it
    movies = movies + WatchingMovie(id, it.title, it.type)
    watchingInfo[id] = moviePart(status = 0, time = 600, updatedSec = updatedMs?.div(1000))
}

fun FakeKinopub.addSubscribedSerial(id: Long, title: String = "Serial $id", updatedMs: Long? = null) {
    val it = serialItem(id, title)
    items[id] = it
    serials = serials + WatchingSerial(id, it.title, it.type, subscribed = true)
    watchingInfo[id] = serialSeason(1 to 2400, -1 to 0, updatedSec = updatedMs?.div(1000))
}
