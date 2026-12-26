package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.HistoryEntry
import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.KinopubApi
import dev.dt.kinopub.data.api.KinopubService
import dev.dt.kinopub.data.api.WatchingInfo
import dev.dt.kinopub.data.prefs.RepoPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class ArchTitle(
    val id: Long, val title: String, val type: String? = null, val year: Int? = null, val imdb: Long? = null,
    val poster: String? = null,
    /** kino.watch's per-episode state and when it was read (0 = never). */
    val watching: ArchWatching? = null, val watchingAt: Long = 0,
)

/** Every episode / part: season (0 = film), number, status (-1 / 0 / 1), seconds, last change (unix s). */
@Serializable
data class ArchWatching(val videos: List<ArchVideo> = emptyList())

@Serializable
data class ArchVideo(val s: Int, val n: Int, val st: Int, val t: Int = 0, val at: Long = 0)

/** One history line: title, season (0 = film), episode, first and last seen (unix s). */
@Serializable
data class ArchView(val id: Long, val s: Int, val n: Int, val first: Long, val last: Long)

@Serializable
data class ArchList(val id: Long, val title: String, val items: List<Long>)

@Serializable
data class ArchiveData(
    val version: Int = 1,
    val updatedAt: Long = 0,
    /** The whole history was read once; later runs stop at the first page with nothing new. */
    val historyComplete: Boolean = false,
    val titles: Map<Long, ArchTitle> = emptyMap(),
    val views: List<ArchView> = emptyList(),
    val lists: List<ArchList> = emptyList(),
    /** Serials with kino.watch's «Я смотрю» subscription. */
    val subscribed: List<Long> = emptyList(),
    val positions: List<LocalPosition> = emptyList(),
    val started: Map<Long, Long> = emptyMap(),
    val played: Map<Long, Long> = emptyMap(),
    val removed: Map<Long, Long> = emptyMap(),
)

/** The newest change of an archived title, epoch ms. */
internal fun ArchWatching.lastMs(): Long = (videos.maxOfOrNull { it.at } ?: 0L) * 1000

/**
 * A whole season watched and the one after it unfinished: The Pitt (S1 done, S2 untouched), Foundation
 * (S2 done, S3 started and left). Not Wednesday (no season finished) nor Andor (all watched).
 */
internal fun ArchWatching.newSeasonWaiting(): Boolean {
    val flat = videos.filter { it.s > 0 }.sortedWith(compareBy({ it.s }, { it.n }))
    val i = flat.indexOfLast { it.st == 1 || it.t > 0 }
    if (i < 0) return false
    val next = flat.drop(i).firstOrNull { it.st != 1 } ?: return false
    val before = flat.lastOrNull { it.s < next.s }?.s ?: return false
    return flat.filter { it.s == before }.all { it.st == 1 }
}

internal fun archWatching(info: WatchingInfo) = ArchWatching(
    info.videos.map { ArchVideo(0, it.number, it.status, it.time, it.updated ?: 0) } +
        info.seasons.flatMap { s -> s.episodes.map { ArchVideo(s.number, it.number, it.status, it.time, it.updated ?: 0) } },
)

/**
 * The owner's own copy of what kino.watch knows about him (owner, 2026-12-26: «если он пропадёт, у нас
 * вся история, всё закончится»): full history, per-episode state, lists, local positions. Kept on the TV,
 * exported to the app's external folder, from where `scripts/history-backup.sh` takes it to a private
 * repo. Nothing is ever deleted here because kino.watch stopped returning it; no tokens inside.
 * It also tells Continue about serials kino.watch lists nowhere ([waitingSerials]).
 */
class Archive(
    private val api: KinopubService,
    private val prefs: RepoPrefs,
    private val positions: () -> List<LocalPosition>,
    dir: File,
    private val exportDir: File?,
    private val now: () -> Long,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val file = File(dir, "archive.json")
    private val lock = Mutex()
    @Volatile private var loaded: ArchiveData? = null

    fun data(): ArchiveData = loaded ?: (runCatching { json.decodeFromString(ArchiveData.serializer(), file.readText()) }.getOrNull() ?: ArchiveData()).also { loaded = it }

    /** Serials with a new season waiting, last watched after [sinceMs]: Continue candidates. */
    fun waitingSerials(sinceMs: Long): List<Item> = data().titles.values
        .filter { t -> t.type in Item.SERIAL_TYPES && t.watching?.let { it.lastMs() >= sinceMs && it.newSeasonWaiting() } == true }
        .map { Item(id = it.id, title = it.title, type = it.type, posters = it.poster?.let { p -> dev.dt.kinopub.data.api.Posters(wide = p) }) }

    /** Brings the copy up to date, at most every [EVERY_MS]; a part that fails keeps what was there. True if it ran. */
    suspend fun refresh(force: Boolean = false): Boolean = withContext(KinopubApi.Background) {
        if (!lock.tryLock()) return@withContext false
        try {
            val old = data()
            if (!force && old.historyComplete && now() - old.updatedAt < EVERY_MS) return@withContext false
            delay(START_DELAY_MS) // Home and its Continue checks go first
            val titles = LinkedHashMap(old.titles)
            fun put(it: Item) {
                val was = titles[it.id]
                titles[it.id] = ArchTitle(
                    it.id, it.title, it.type ?: was?.type, it.year ?: was?.year, it.imdb ?: was?.imdb,
                    it.posters?.wide ?: it.posters?.big ?: it.posters?.medium ?: was?.poster, was?.watching, was?.watchingAt ?: 0,
                )
            }
            val views = old.views.associateByTo(LinkedHashMap()) { Triple(it.id, it.s, it.n) }
            val complete = readHistory(old.historyComplete, views, ::put)
            val lists = attempt("lists") {
                api.bookmarkFolders().map { f ->
                    val items = ArrayList<Item>()
                    var page = 1
                    while (page <= 50) {
                        val r = api.bookmarkItems(f.id, page)
                        items += r.items
                        if (r.items.isEmpty() || page >= (r.pagination?.total ?: 1)) break
                        page++
                    }
                    items.forEach(::put)
                    ArchList(f.id, f.title, items.map { it.id }.distinct())
                }
            } ?: old.lists
            val subscribed = attempt("serials") {
                val all = api.watchingSerials()
                all.forEach { put(Item(id = it.id, title = it.title, type = it.type, posters = it.posters)) }
                all.filter { it.subscribed }.map { it.id }
            } ?: old.subscribed
            attempt("movies") { api.watchingMovies().forEach { put(Item(id = it.id, title = it.title, type = it.type, posters = it.posters)) } }

            // Per-episode state: titles never read, viewed since, or serials that may have a new season.
            val lastView = views.values.groupBy { it.id }.mapValues { (_, v) -> v.maxOf { it.last } * 1000 }
            val due = titles.values.filter { t ->
                t.watchingAt == 0L || (lastView[t.id] ?: 0L) > t.watchingAt ||
                    now() - t.watchingAt > if (t.type in Item.SERIAL_TYPES) SERIAL_RECHECK_MS else FILM_RECHECK_MS
            }.sortedWith(compareBy<ArchTitle> { it.watchingAt }.thenByDescending { it.type in Item.SERIAL_TYPES }.thenByDescending { lastView[it.id] ?: 0L })
            var read = 0
            // Saved along the way: the app may be closed minutes before 150 paced checks are done.
            suspend fun snapshot() = ArchiveData(
                updatedAt = if (due.size > read || !complete) old.updatedAt else now(), // more to read: go on at the next Home load
                historyComplete = complete, titles = LinkedHashMap(titles), views = views.values.sortedByDescending { it.last },
                lists = lists, subscribed = subscribed, positions = positions(),
                started = prefs.startedAt(), played = prefs.playedAt(), removed = prefs.removedAt(),
            )
            for (t in due.take(MAX_CHECKS)) {
                delay(PACE_MS) // back to back they drew a 429 every 5 s and held up Home (2026-12-26)
                val info = attempt("watching ${t.id}") { api.watching(t.id) } ?: break // kino.watch is down: next time
                titles[t.id] = t.copy(watching = archWatching(info), watchingAt = now())
                if (++read % 25 == 0) save(snapshot())
            }
            val next = snapshot()
            save(next)
            android.util.Log.i("denopub", "archive: ${next.titles.size} titles, ${next.views.size} views (complete=$complete), ${lists.size} lists, " +
                "read $read of ${due.size} due; new season waiting: " + next.titles.values.filter { it.watching?.newSeasonWaiting() == true }.joinToString { it.title.take(18) })
            true
        } finally {
            lock.unlock()
        }
    }

    /** Newest first; after the first full read, stops at a page that brings nothing new. */
    private suspend fun readHistory(wasComplete: Boolean, views: MutableMap<Triple<Long, Int, Int>, ArchView>, put: (Item) -> Unit): Boolean {
        var prev: Set<Any> = emptySet()
        for (page in 1..MAX_PAGES) {
            val entries: List<HistoryEntry> = attempt("history page $page") { if (page > 1) delay(PACE_MS); api.history(page) } ?: return wasComplete
            var fresh = 0
            val keys = HashSet<Any>()
            entries.forEach { h ->
                put(h.item)
                val v = ArchView(h.item.id, h.media?.snumber ?: 0, h.media?.number ?: 1, h.firstSeen, h.lastSeen)
                val k = Triple(v.id, v.s, v.n)
                keys += k
                if (views[k]?.last != v.last) { views[k] = v; fresh++ }
            }
            // Past the end kino.watch may answer an empty page or repeat the last one.
            // A first read cut short by an outage must go through its known pages again.
            if (entries.isEmpty() || keys == prev || (wasComplete && fresh == 0)) return true
            prev = keys
        }
        return true
    }

    private fun save(d: ArchiveData) {
        loaded = d
        val text = json.encodeToString(ArchiveData.serializer(), d)
        runCatching {
            val tmp = File(file.path + ".tmp"); tmp.writeText(text); tmp.renameTo(file)
            exportDir?.let { it.mkdirs(); File(it, "archive.json").writeText(text) }
        }.onFailure { android.util.Log.w("denopub", "archive: not saved: ${it.message}") }
    }

    private suspend fun <T> attempt(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("denopub", "archive: $what failed: ${e.message?.take(120)}")
        null
    }

    private companion object {
        const val EVERY_MS = 12 * 3600_000L
        const val SERIAL_RECHECK_MS = 7 * DAY
        const val FILM_RECHECK_MS = 90 * DAY
        const val MAX_CHECKS = 150
        const val PACE_MS = 1_500L
        const val START_DELAY_MS = 20_000L
        const val MAX_PAGES = 400
    }
}
private const val DAY = 24 * 3600_000L
