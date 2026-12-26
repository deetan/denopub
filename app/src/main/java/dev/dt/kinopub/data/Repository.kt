package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.KinopubApi
import dev.dt.kinopub.data.api.KinopubService
import dev.dt.kinopub.data.api.Video
import dev.dt.kinopub.data.api.WatchingInfo
import dev.dt.kinopub.data.prefs.RepoPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where to start playback: one tap on a home card goes straight here. */
@kotlinx.serialization.Serializable
data class ResumeTarget(
    val itemId: Long,
    val season: Int?,          // null for movies
    val episode: Int,          // episode number, or part number for movies
    val startSec: Int,
)

@kotlinx.serialization.Serializable
data class ContinueEntry(
    val itemId: Long,
    val title: String,
    val poster: String?,
    val isSerial: Boolean,
    val target: ResumeTarget,
    val durationSec: Int,
    val newEpisodes: Int,
    val remainingEpisodes: Int,
    val isKids: Boolean = false,
    val lastActivityMs: Long = 0,      // max(last watched, "Начал смотреть"); sort key
) {
    /** "S2·E5" for serials, null for movies. */
    val episodeLabel: String? get() = target.season?.let { "S$it·E${target.episode}" }
    val progress: Float get() = if (durationSec > 0) target.startSec.toFloat() / durationSec else 0f
}

@kotlinx.serialization.Serializable
data class WishlistEntry(val item: Item, val isNew: Boolean)

/** A kino.pub bookmark folder other than the wishlist (e.g. a kid's list): one Home row each. */
@kotlinx.serialization.Serializable
data class BookmarkList(val id: Long, val title: String, val items: List<Item>)

/** A bookmark folder and whether a title is in it (the list picker). */
data class ListState(val id: Long, val title: String, val inIt: Boolean)

@kotlinx.serialization.Serializable
data class HomeData(
    val continueWatching: List<ContinueEntry>,   // all, most recent first
    val wishlist: List<WishlistEntry>,
    val freshMovies: List<Item>,
    val freshSerials: List<Item>,
    val hot: List<Item>,
    // Defaults: home.json written by older versions has neither field and must still load (R6).
    val lists: List<BookmarkList> = emptyList(),   // other bookmark folders, after the wishlist
    val goodRecent: List<Item> = emptyList(),      // «Лучшее за 2 года», last row
) {
    val newInWishlist: Int get() = wishlist.count { it.isNew }
    val continueAdult: List<ContinueEntry> get() = continueWatching.filterNot { it.isKids }
    val continueSerials: List<ContinueEntry> get() = continueAdult.filter { it.isSerial }
    val continueMovies: List<ContinueEntry> get() = continueAdult.filterNot { it.isSerial }
    val continueKids: List<ContinueEntry> get() = continueWatching.filter { it.isKids }
}

/**
 * Kids row rule: animation and children's genres. "Семейный" alone is not enough — plenty of
 * family films are grown-up viewing — and "Аниме" is mostly not for kids.
 */
fun isKidsContent(item: Item): Boolean = item.genres.any { g ->
    val t = g.title.orEmpty().lowercase()
    t.startsWith("мульт") || t.startsWith("детск")
}

/**
 * Pure: one title's progress → its Continue card, or null. Unit-tested (R3, R5).
 * [explicit]: the user started this title here ("Начал смотреть" or played it). Then a title
 * with no progress yet still gets a card, starting from its first unwatched part/episode —
 * kino.pub ignores tiny marktime values, so "Начал смотреть" alone left nothing to resume.
 */
internal fun resumeEntry(item: Item, info: WatchingInfo, newEpisodes: Int, explicit: Boolean = false): ContinueEntry? {
    val poster = item.posters?.wide ?: item.posters?.big ?: item.posters?.medium
    if (info.seasons.isNotEmpty()) {
        val flat = info.seasons.sortedBy { it.number }.flatMap { s ->
            s.episodes.sortedBy { it.number }.map { s.number to it }
        }
        // First episode after the last one touched that is not finished.
        // marktime stores time without touching status: "in progress" = time > 0, status != 1.
        val lastTouched = flat.indexOfLast { (_, e) -> e.status == 1 || e.time > 0 }
        if (lastTouched < 0 && !explicit && newEpisodes == 0) return null // never touched
        val next = flat.drop(maxOf(lastTouched, 0)).firstOrNull { (_, e) -> e.status != 1 }
            ?: return null // fully watched, nothing new
        val (season, ep) = next
        val remaining = flat.count { (_, e) -> e.status != 1 }
        return ContinueEntry(
            item.id, item.title, poster, isSerial = true,
            target = ResumeTarget(item.id, season, ep.number, ep.time),
            durationSec = ep.duration, newEpisodes = newEpisodes, remainingEpisodes = remaining,
        )
    }
    val part = info.videos.firstOrNull { it.status != 1 && (it.status == 0 || it.time > 0) }
        ?: info.videos.firstOrNull { explicit && it.status != 1 }
        ?: return null
    return ContinueEntry(
        item.id, item.title, poster, isSerial = false,
        target = ResumeTarget(item.id, null, part.number, part.time),
        durationSec = part.duration, newEpisodes = 0, remainingEpisodes = 0,
    )
}

/**
 * One Home row after a reload (R4 vs R6). A failed load keeps the previous row — a sleeping
 * Chromecast's dead network once wiped Home down to the Sport row. A successful empty load is the
 * truth (the last wishlist item was removed) unless [emptyMeansFailed]: the fresh/hot catalogue rows
 * are never really empty, so for them empty still means "didn't load".
 */
/**
 * «Лучшее за 2 года» filter, pure: films (no serials) from [fromYear] on with IMDb ≥ 7 and ≥ 1000
 * votes (0/missing votes = unknown, kept), each id once, best first by rating then votes. No cap
 * (owner, 2026-12-12): this is the whole pool; the row shows [goodBatch] of it at a time.
 */
internal fun goodRecentFilter(items: List<Item>, fromYear: Int): List<Item> =
    items.distinctBy { it.id }
        .filter { !it.isSerial && (it.imdbRating ?: 0.0) >= GOOD_MIN_IMDB && (it.year ?: 0) >= fromYear }
        .filter { val v = it.imdbVotes ?: 0; v == 0 || v >= GOOD_MIN_VOTES }
        .sortedWith(compareByDescending<Item> { it.imdbRating ?: 0.0 }.thenByDescending { it.imdbVotes ?: 0 })

/**
 * Years of «Лучшее за 2 года», pure (owner, 2026-12-12): January–April the last two full years plus
 * this one (Jan 2027 → 2025–2027, the new year has few films yet); from May on last year and this one.
 */
internal fun goodYears(nowMs: Long): IntRange {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
    val year = c.get(java.util.Calendar.YEAR)
    return (if (c.get(java.util.Calendar.MONTH) < java.util.Calendar.MAY) year - 2 else year - 1)..year
}

/**
 * One screenful of the «Лучшее за 2 года» pool, pure: batch [index] of [perRow] (the rec rows'
 * count), wrapping to the start after the last one, which may be short. The ↻ card bumps [index].
 */
internal fun goodBatch(pool: List<Item>, index: Int, perRow: Int = RecsState.PER_ROW): List<Item> {
    if (pool.isEmpty()) return emptyList()
    val batches = (pool.size + perRow - 1) / perRow
    val b = Math.floorMod(index, batches)
    return pool.subList(b * perRow, minOf(pool.size, b * perRow + perRow))
}

internal const val GOOD_MIN_IMDB = 7.0
internal const val GOOD_MIN_VOTES = 1000 // a 9.1 from 40 votes is noise
internal const val GOOD_PAGES = 40 // × 50: a safety stop; with conditions[] honoured there are far fewer
internal const val GOOD_RECHECK_MS = 3 * 86_400_000L // an untouched film's /watching is re-asked after this
internal const val GOOD_TTL_MS = 6 * 3600_000L // the pool reloads at most this often (6 kino.pub calls)

/** Rows that never show watched titles, without [ids]; the wishlist and other folders stay as they are. */
internal fun HomeData.withoutTitles(ids: Set<Long>): HomeData = if (ids.isEmpty()) this else copy(
    continueWatching = continueWatching.filter { it.itemId !in ids },
    goodRecent = goodRecent.filter { it.id !in ids },
)

/**
 * Where focus goes when the card [key] leaves: the next card of its row, else the previous one, else
 * the first card of the rows below, else above. [rows] = (focus key, title id) as on screen. A
 * vanishing focused card strands the remote.
 */
internal fun cardAfterRemoval(rows: List<List<Pair<String, Long>>>, key: String?, gone: Set<Long>): String? {
    val r = rows.indexOfFirst { row -> row.any { it.first == key } }
    if (r < 0) return null
    val i = rows[r].indexOfFirst { it.first == key }
    if (rows[r][i].second !in gone) return key
    val order = rows[r].drop(i + 1) + rows[r].take(i).reversed() + rows.drop(r + 1).flatten() + rows.take(r).reversed().flatten()
    return order.firstOrNull { it.second !in gone }?.first
}

internal fun <T> homePart(old: List<T>?, loaded: Result<List<T>>, emptyMeansFailed: Boolean = false): List<T> =
    loaded.getOrNull()?.takeIf { !(emptyMeansFailed && it.isEmpty()) } ?: old.orEmpty()

class Repository(
    private val api: KinopubService,
    private val prefs: RepoPrefs,
    private val cacheDir: java.io.File,
    /** Where an outbox flush runs when triggered by another call; null (tests) = inline. */
    private val scope: kotlinx.coroutines.CoroutineScope? = null,
    /** Where the owner's own history copy is exported for the backup script ([Archive]). */
    exportDir: java.io.File? = null,
    private val now: () -> Long = System::currentTimeMillis, // injectable for the 30/120-day tests (trailing lambda)
) {
    /** Positions saved by the player, kept on the TV; the unsent ones are the marktime outbox. */
    val positions = PositionStore(java.io.File(cacheDir, "positions.json"), now)

    /** Full history, lists and per-episode state, independent of kino.watch. */
    val archive = Archive(api, prefs, positions::all, cacheDir, exportDir, now)

    /** True when the copy now knows of serials with a new season that Continue has not seen yet. */
    suspend fun refreshArchive(): Boolean {
        fun waiting() = archive.waitingSerials(now() - NEW_SEASON_MAX_AGE_MS).map { it.id }.toSet()
        val before = waiting()
        return archive.refresh() && (waiting() - before).isNotEmpty()
    }

    private val cacheJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val homeCache get() = java.io.File(cacheDir, "home.json")

    /** Last Home shown, so launch can render instantly while the network catches up. */
    fun cachedHome(): HomeData? = runCatching {
        cacheJson.decodeFromString(HomeData.serializer(), homeCache.readText())
    }.getOrNull()?.let { h -> h.copy(continueWatching = h.continueWatching.mapNotNull { localOver(it) }) }

    /** Home rows already on screen brought up to this TV's positions (Back from the player, before the reload lands). */
    fun withLocalPositions(d: HomeData): HomeData = d.copy(continueWatching = d.continueWatching.mapNotNull { localOver(it) })

    /** A deep link's resume point (Google TV row, frozen at its last sync) moved to this TV's newer save. */
    fun freshTarget(t: ResumeTarget): ResumeTarget =
        cachedHome()?.continueWatching?.firstOrNull { it.itemId == t.itemId }?.target ?: t

    /** A Continue card built earlier, brought up to this TV's newer positions (null = finished here since). */
    private fun localOver(e: ContinueEntry): ContinueEntry? = overlayEntry(e, positions.forItem(e.itemId), positions.title(e.itemId))

    /**
     * Continue cards from this TV alone, for titles played here in the last [LOCAL_CONTINUE_MS] that are
     * not in [have]: Continue keeps working while kino.watch is down (owner, 2026-12-13).
     */
    internal suspend fun localContinue(have: Set<Long>): List<ContinueEntry> {
        val cut = now() - LOCAL_CONTINUE_MS
        val kids = runCatching { prefs.kidsFlags() }.getOrDefault(emptyMap())
        return positions.lastAt().filter { (id, at) -> at >= cut && id !in have }.keys.mapNotNull { id ->
            val t = positions.title(id) ?: return@mapNotNull null
            localEntry(t, positions.forItem(id), kids[id] == true)
        }.also { l -> if (l.isNotEmpty()) android.util.Log.i("denopub", "continue: ${l.size} from local positions: " + l.joinToString { "${it.itemId}:${it.title.take(16)}" }) }
    }

    /**
     * Titles just marked watched: off Continue, «Лучшее за 2 года» and the recommendations from the
     * press on (owner, 2026-12-26), whatever stale data lands meanwhile. A failed write, un-marking,
     * «Начал смотреть» or playing it again takes the id out; a serial also leaves after the next Home
     * load, because it may get new episodes.
     */
    private val _gone = kotlinx.coroutines.flow.MutableStateFlow<Set<Long>>(emptySet())
    val gone: kotlinx.coroutines.flow.StateFlow<Set<Long>> = _gone
    /** Serials in [gone] whose write kino.watch accepted. */
    private val goneSerials = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    /** Told after a whole title was marked (true) or un-marked: the recommendations keep their own cache. */
    var onTitleWatched: (Long, Boolean) -> Unit = { _, _ -> }

    private fun unhide(id: Long) { _gone.update { it - id }; goneSerials -= id }

    private fun saveHome(d: HomeData) {
        runCatching { homeCache.writeText(cacheJson.encodeToString(HomeData.serializer(), d)) }
    }

    @Volatile private var wishlistFolderId: Long? = null
    // wishlist() and otherLists() load in parallel; without this both could create the folder.
    private val wishlistFolderLock = kotlinx.coroutines.sync.Mutex()

    /**
     * A part that fails keeps its previous content (R6: an offline load once wiped Home down to the
     * Sport row and saved that over the cache). A part that loads fine but empty is shown empty
     * (R4: removing the last wishlist item used to bring the old row back). See [homePart];
     * [continueWatching] throws instead of returning a silently empty list when its checks failed.
     */
    suspend fun home(): HomeData = coroutineScope {
        // Unsent positions go out alongside the rows (Continue lays them over anyway); never holds Home up.
        scope?.launch { flushOutbox() } ?: flushOutbox()
        val prev = cachedHome()
        val settled = goneSerials.toSet()
        // A failed Continue keeps the previous row (R6) plus titles played here since (local-first).
        val prevContinue = prev?.continueWatching.orEmpty().let { old ->
            (old + localContinue(old.map { it.itemId }.toSet())).sortedByDescending { it.lastActivityMs }
        }
        // [name] is spelled out: R8 renames classes, so a logged exception alone reads "g8.a".
        suspend fun <T> part(name: String, old: List<T>?, emptyMeansFailed: Boolean = false, load: suspend () -> List<T>): List<T> {
            val r = try { Result.success(load()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
            r.exceptionOrNull()?.let {
                android.util.Log.w("denopub", "home: $name failed: ${it.message?.take(200) ?: "error"}, keeping ${old?.size ?: 0}")
            }
            return homePart(old, r, emptyMeansFailed)
        }
        val cont = async { part("continue", prevContinue) { continueWatching() } }
        val wish = async { part("wishlist", prev?.wishlist) { wishlist() } }
        val fm = async { part("fresh movies", prev?.freshMovies, emptyMeansFailed = true) { api.fresh("movie").items } }
        val fs = async { part("fresh serials", prev?.freshSerials, emptyMeansFailed = true) { api.fresh("serial").items } }
        val hot = async { part("hot", prev?.hot, emptyMeansFailed = true) { api.hot("movie").items } }
        // Other folders: an empty result is the truth (last item removed), a failure keeps the rows.
        val lists = async { part("lists", prev?.lists) { otherLists() } }
        // «Лучшее за 2 года» is not loaded here: six pages would hold up every row. [refreshGoodPool]
        // loads it alongside; this takes whatever pool is current at save time.
        val rest = HomeData(cont.await(), wish.await(), fm.await(), fs.await(), hot.await(), lists.await())
        cacheLock.withLock {
            // This load asked kino.watch after those serials were marked: what it says now is current.
            settled.forEach(::unhide)
            val good = goodPool ?: cachedHome()?.goodRecent ?: prev?.goodRecent.orEmpty()
            rest.copy(goodRecent = good).withoutTitles(gone.value).also(::saveHome)
        }
    }

    // The «Лучшее за 2 года» pool: loaded apart from home() (see there), shared through this field.
    @Volatile private var goodPool: List<Item>? = null
    @Volatile private var goodPoolAt = 0L
    private val goodLoad = kotlinx.coroutines.sync.Mutex()
    // home() and refreshGoodPool() both write home.json; one at a time, each from the latest copy.
    private val cacheLock = kotlinx.coroutines.sync.Mutex()

    /**
     * Loads the «Лучшее за 2 года» pool ([goodRecent]) in the background, at most every 6 h, and
     * patches it into home.json. A failed or empty load keeps the previous pool (R6). Returns the
     * current pool.
     */
    suspend fun refreshGoodPool(): List<Item> = goodLoad.withLock {
        goodPool?.let { if (now() - goodPoolAt < GOOD_TTL_MS) return@withLock it }
        val old = goodPool ?: cachedHome()?.goodRecent
        val loaded = kotlinx.coroutines.withContext(dev.dt.kinopub.data.api.KinopubApi.Background) {
            runCatching { goodRecent() }
        }
        loaded.exceptionOrNull()?.let {
            if (it is kotlinx.coroutines.CancellationException) throw it
            android.util.Log.w("denopub", "good recent: failed (${it.message?.take(120)}), keeping ${old?.size ?: 0}")
        }
        val pool = homePart(old, loaded, emptyMeansFailed = true)
        if (loaded.getOrNull()?.isNotEmpty() == true) goodPoolAt = now()
        cacheLock.withLock {
            val left = pool.filter { it.id !in gone.value } // marked watched while this was loading
            goodPool = left
            cachedHome()?.let { saveHome(it.copy(goodRecent = left)) }
            left
        }
    }

    /**
     * Everything in progress, most recently watched first. History gives the order and the
     * last-touched episode; /watching gives exact per-episode status to pick the resume point.
     */
    suspend fun continueWatching(): List<ContinueEntry> = coroutineScope {
        // One binge can fill a whole history page, so read two.
        val history = async { api.history(1) + runCatching { api.history(2) }.getOrDefault(emptyList()) }
        val serials = async { api.watchingSerials() }
        val movies = async { api.watchingMovies() }

        val newCounts = serials.await().associate { it.id to it.newEpisodes }

        // One recency per title = latest of: last watched (kino.pub history, newest first) or
        // pressed "Начал смотреть" (local). The row is sorted by it, newest first.
        val lastWatchedMs = HashMap<Long, Long>()
        history.await().forEach { h -> lastWatchedMs.merge(h.item.id, h.lastSeen * 1000, ::maxOf) }
        // kino.pub history can miss titles entirely (Peppa never showed up there), so local
        // playback and "Начал смотреть" stamps count too.
        // No expiry (R3): a film started with «Начал смотреть» and never played stays on the row until
        // it is finished or removed («Убрать из «Продолжить»» clears the stamp); an old stamp just
        // sorts low. A 30-day cut-off once dropped such films silently.
        val started = prefs.startedAt()
        val played = prefs.playedAt()
        val localAt = positions.lastAt() // local-first progress: the newest save on this TV counts too
        fun recency(id: Long) = maxOf(lastWatchedMs[id] ?: 0L, started[id] ?: 0L, played[id] ?: 0L, localAt[id] ?: 0L)

        val candidates = LinkedHashMap<Long, Item>()
        val listed = (serials.await().map { Item(id = it.id, title = it.title, type = it.type, posters = it.posters) } +
            movies.await().map { Item(id = it.id, title = it.title, type = it.type, posters = it.posters) }).associateBy { it.id }
        // Started titles first, so a fresh "Начал смотреть" is never cut by the candidate limit.
        (played.keys + started.keys + localAt.filterValues { now() - it < LOCAL_CONTINUE_MS }.keys).forEach { id -> (listed[id] ?: runCatching { api.item(id) }.getOrNull())?.let { candidates.putIfAbsent(id, it) } }
        history.await().forEach { candidates.putIfAbsent(it.item.id, it.item) }
        // Subscribed serials ("Я смотрю") and unfinished movies belong on the row even without
        // recent history (they sort after anything with a timestamp).
        serials.await().filter { it.subscribed }.forEach { candidates.putIfAbsent(it.id, listed.getValue(it.id)) }
        movies.await().forEach { candidates.putIfAbsent(it.id, listed.getValue(it.id)) }
        // Unsubscribed serials with progress: older views fall off the two history pages (Foundation,
        // stopped in S3·E1, was missing from the row). Any with an episode left counts, also when the
        // last one was watched to its end (owner, 2026-12-26: «там точно не все»; only half-watched ones
        // used to). Long-dropped shows must not flood the row: touched in the last 120 days, and not
        // since removed with «Убрать из «Продолжить»» (clearing history may leave episodes watched).
        val unsubscribed = HashSet<Long>()
        val removed = prefs.removedAt()
        val failed = java.util.concurrent.atomic.AtomicInteger()
        val failedIds = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
        val updated = java.util.concurrent.ConcurrentHashMap<Long, Long>()
        serials.await().filter { !it.subscribed }.forEach { if (candidates.putIfAbsent(it.id, listed.getValue(it.id)) == null) unsubscribed += it.id }

        // Serials kino.watch lists nowhere: a season finished long ago, the next one out since (The Pitt,
        // owner 2026-12-26). Found in the archive of the whole history.
        archive.waitingSerials(now() - NEW_SEASON_MAX_AGE_MS).forEach { if (candidates.putIfAbsent(it.id, it) == null) unsubscribed += it.id }

        // Kids/adult comes from a persistent cache only, so Home never waits on /items calls;
        // unknown titles are classified afterwards by classifyKids().
        val kids = prefs.kidsFlags()
        android.util.Log.i("denopub", "continue: ${candidates.size} candidates: " +
            candidates.values.joinToString { "${it.id}:${it.title.take(16)}" })
        // Every candidate is checked — no cap (R2). A cap of 80 cut off subscriptions without recent
        // history (Peppa) and, once unsubscribed serials joined, the tail of the list silently.
        // Background lane: ~60 calls at once on every wake-up drew kino.pub's 429 (see KinopubApi.throttled).
        candidates.values.map { item ->
            async(dev.dt.kinopub.data.api.KinopubApi.Background) {
                runCatching {
                    val info = localOver(item.id, api.watching(item.id))
                    // kino.pub's own "last changed" per episode: a recency signal that history misses.
                    val updatedMs = (info.seasons.flatMap { it.episodes } + info.videos).mapNotNull { it.updated }.maxOrNull()?.times(1000) ?: 0L
                    updated[item.id] = updatedMs
                    val stale = item.id in unsubscribed && (now() - updatedMs > (if (archWatching(info).newSeasonWaiting()) NEW_SEASON_MAX_AGE_MS else UNSUBSCRIBED_MAX_AGE_MS) || updatedMs <= (removed[item.id] ?: 0L))
                    (if (stale) null else resumeEntry(item, info, newCounts[item.id] ?: 0, explicit = item.id in started || item.id in played))
                        ?.copy(isKids = kids[item.id] == true, lastActivityMs = maxOf(recency(item.id), updatedMs))
                        .also {
                            if (it != null) return@also
                            val eps = info.seasons.flatMap { s -> s.episodes } + info.videos
                            android.util.Log.i("denopub", "continue: dropped ${item.id} ${item.title} (${if (stale) "old or removed" else "nothing to resume"}; " +
                                "watched ${eps.count { e -> e.status == 1 }}/${eps.size}, last ${java.text.SimpleDateFormat("dd.MM.yy", java.util.Locale.ROOT).format(updatedMs)})")
                        }
                }.onFailure { failed.incrementAndGet(); failedIds += item.id; android.util.Log.w("denopub", "continue: failed ${item.id} ${item.title}: ${it.message?.take(200)}") }
                    .getOrNull()
            }
        }.awaitAll().filterNotNull()
            .also { list ->
                // Nothing to show *because* checks failed (dead network after sleep) is a failed
                // load, not an empty row: Home keeps the previous one (R6).
                if (list.isEmpty() && failed.get() > 0)
                    throw java.io.IOException("continue: ${failed.get()} of ${candidates.size} checks failed, nothing loaded")
            }
            .let { list -> list + keptForFailedChecks(failedIds, list) { recency(it) } }
            .sortedByDescending { it.lastActivityMs } // stable: untimed keep candidate order
            .also { list ->
                val fmt = java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.ROOT)
                list.forEach { e ->
                    android.util.Log.i("denopub", "continue: order ${e.title.take(18)} kids=${e.isKids} " +
                        "history=${lastWatchedMs[e.itemId]?.let { fmt.format(it) }} updated=${updated[e.itemId]?.takeIf { it > 0 }?.let { fmt.format(it) }} started=${started[e.itemId]?.let { fmt.format(it) }} " +
                        "played=${played[e.itemId]?.let { fmt.format(it) }}")
                }
            }
    }

    /**
     * R6, partial failure: kino.pub answered 502 to 37 of 38 /watching checks and the one title left
     * replaced the whole Continue row. A candidate whose check failed keeps its entry from the cached
     * Home (its activity refreshed from [recency]); one with no previous entry stays out.
     */
    private fun keptForFailedChecks(failedIds: Set<Long>, loaded: List<ContinueEntry>, recency: (Long) -> Long): List<ContinueEntry> {
        if (failedIds.isEmpty()) return emptyList()
        val have = loaded.map { it.itemId }.toSet()
        // cachedHome() has already moved each card to a newer position saved on this TV.
        val kept = cachedHome()?.continueWatching.orEmpty()
            .filter { it.itemId in failedIds && it.itemId !in have }
        // No previous card but played here: built from the local positions.
        val local = (failedIds - have - kept.map { it.itemId }.toSet()).mapNotNull { id ->
            positions.title(id)?.let { localEntry(it, positions.forItem(id)) }
        }
        android.util.Log.i("denopub", "continue: kept ${kept.size} previous entries for failed checks" + if (local.isNotEmpty()) ", ${local.size} from local positions" else "")
        return (kept + local).map { it.copy(lastActivityMs = maxOf(it.lastActivityMs, recency(it.itemId))) }
    }

    /** Titles in [entries] not yet classified as kids/adult. */
    suspend fun unclassified(entries: List<ContinueEntry>): List<Long> {
        val known = prefs.kidsFlags().keys
        return entries.map { it.itemId }.filter { it !in known }
    }

    /** Fetches genres for [ids] and stores the verdict; returns ids that turned out to be kids'. */
    suspend fun classifyKids(ids: List<Long>): Set<Long> = coroutineScope {
        val flags = ids.map { id -> async(dev.dt.kinopub.data.api.KinopubApi.Background) { id to runCatching { isKidsContent(api.item(id)) }.getOrNull() } }
            .awaitAll().mapNotNull { (id, k) -> k?.let { id to it } }.toMap()
        prefs.saveKidsFlags(flags)
        flags.filterValues { it }.keys
    }

    // ---------- Wishlist = a kinopub bookmark folder ----------

    private suspend fun wishlistFolder(): Long = wishlistFolderId ?: wishlistFolderLock.withLock {
        wishlistFolderId?.let { return@withLock it }
        val folders = api.bookmarkFolders()
        val found = folders.firstOrNull { it.title.trim().lowercase() in WISHLIST_NAMES }
        val id = found?.id ?: api.createBookmarkFolder(WISHLIST_TITLE)?.id
            ?: api.bookmarkFolders().first { it.title == WISHLIST_TITLE }.id
        wishlistFolderId = id
        id
    }

    /** Another folder with a wishlist name (an old spare "Wishlist"): not a list of its own. */
    private fun spareWishlist(title: String) = title.trim().lowercase() in WISHLIST_NAMES

    /**
     * Every bookmark folder except the wishlist (and spare wishlist-named ones), in kino.pub's
     * order, with its items; empty folders are skipped. One failed folder fails the whole part, so
     * Home keeps the previous rows (R6).
     */
    suspend fun otherLists(): List<BookmarkList> = coroutineScope {
        val wish = wishlistFolder()
        api.bookmarkFolders().filter { it.id != wish && !spareWishlist(it.title) }
            .map { f -> async { BookmarkList(f.id, f.title.trim(), api.bookmarkItems(f.id).items.distinctBy { it.id }) } }
            .awaitAll()
            .also { ls -> android.util.Log.i("denopub", "lists: " + ls.joinToString { "\"${it.title}\" ${it.items.size}" }) }
            .filter { it.items.isNotEmpty() }
    }

    /** Every folder, the wishlist first, with this title's membership (the list picker). */
    suspend fun listsFor(itemId: Long): List<ListState> = coroutineScope {
        val wish = wishlistFolder()
        val folders = async { api.bookmarkFolders() }
        val mine = api.itemFolders(itemId).map { it.id }.toSet()
        // A spare wishlist-named folder stays only while this title is in it, so it can be taken out.
        val all = folders.await().filter { it.id == wish || !spareWishlist(it.title) || it.id in mine }
            .distinctBy { it.id }
            .map { ListState(it.id, it.title.trim(), it.id in mine) }
        all.filter { it.id == wish } + all.filter { it.id != wish }
    }

    /** Add to / remove from any folder; the wishlist goes through [setWishlisted] (R4, its log line). */
    suspend fun setInList(itemId: Long, folder: Long, on: Boolean) {
        if (folder == wishlistFolder()) { setWishlisted(itemId, on); return }
        if (on) {
            if (api.itemFolders(itemId).none { it.id == folder }) api.addBookmark(itemId, folder)
        } else removeFromFolder(itemId, folder)
    }

    /** «Убрать из «X»»: like the wishlist (R4), repeats until `get-item-folders` confirms. Returns true if still in. */
    suspend fun removeFromFolder(itemId: Long, folder: Long): Boolean {
        if (folder == wishlistFolder()) return setWishlisted(itemId, false)
        return removeUntilGone(itemId, folder, "lists")
    }

    /** kino.pub can hold the same item in a folder more than once; remove until it's gone. */
    private suspend fun removeUntilGone(itemId: Long, folder: Long, tag: String): Boolean {
        repeat(4) {
            api.removeBookmark(itemId, folder)
            if (api.itemFolders(itemId).none { it.id == folder }) return false
        }
        android.util.Log.w("denopub", "$tag: $itemId still in folder $folder after removal")
        return api.itemFolders(itemId).any { it.id == folder }
    }

    // ---------- «Лучшее за 2 года» ----------

    /**
     * Every film of [goodYears] with IMDb ≥ 7, best first ([goodRecentFilter]): the whole pool. Asks
     * kino.pub to filter (`conditions[]=imdb_rating>=7`, UNVERIFIED) but filters again here; reads
     * every popular-first page up to [GOOD_PAGES] (a safety stop, for when the condition is ignored).
     * If page 1 is refused with the condition, asks without; a later page failing keeps what was read.
     */
    suspend fun goodRecent(): List<Item> {
        val years = goodYears(now())
        val from = years.first
        val to = years.last
        var condition: String? = "imdb_rating>=${GOOD_MIN_IMDB.toInt()}"
        val read = ArrayList<Item>()
        var page = 1
        while (page <= GOOD_PAGES) {
            val r = try {
                api.items("movie", "$from-$to", condition, "views-", page, 50)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Only a refusal (4xx) means "no conditions[] here"; a 502 / outage is just a failure.
                if (page == 1 && condition != null && (e !is dev.dt.kinopub.data.api.ApiException || e.code in 400..499)) {
                    android.util.Log.w("denopub", "good recent: kino.pub refused conditions[] (${e.message?.take(120)}), filtering here only")
                    condition = null
                    continue
                }
                if (page == 1) throw e
                android.util.Log.w("denopub", "good recent: page $page failed (${e.message?.take(120)}), keeping ${page - 1} pages")
                break
            }
            read += r.items
            val pages = r.pagination?.total?.takeIf { it > 0 } ?: 1
            if (r.items.isEmpty() || page >= pages) break
            page++
        }
        val good = goodRecentFilter(read, from)
        val hidden = prefs.goodHidden()
        val touched = goodTouched(good.filter { it.id !in hidden })
        return good.filter { it.id !in hidden && it.id !in touched }.also { kept ->
            android.util.Log.i("denopub", "good recent: $from-$to pages ${minOf(page, GOOD_PAGES)}, read ${read.size}, kept ${kept.size}" +
                " (watched/started ${good.count { it.id in touched }}, hidden ${good.count { it.id in hidden }})" +
                (kept.firstOrNull()?.let { ", top ${it.title} ${it.imdbRating}" } ?: ""))
        }
    }

    @kotlinx.serialization.Serializable
    private data class GoodWatchCache(
        val touched: Set<Long> = emptySet(),          // watched or started on kino.pub: for good
        val checked: Map<Long, Long> = emptyMap(),    // id → when /watching said "untouched"
    )
    private val goodWatchFile get() = java.io.File(cacheDir, "good-watch.json")

    /**
     * Which of [films] were watched or started on kino.pub, like the Recommender's `touched`: history
     * (2 pages), unfinished films and local "Начал смотреть"/playback stamps are cheap; the rest get
     * one /watching each, cached in good-watch.json (touched for good, untouched re-checked after
     * [GOOD_RECHECK_MS]), 4 at a time on the caller's (background) lane. A failed check counts as
     * untouched this time and is retried on the next load.
     */
    private suspend fun goodTouched(films: List<Item>): Set<Long> = coroutineScope {
        val cache = goodWatchCache()
        val touched = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>().apply { addAll(cache.touched) }
        runCatching { api.history(1) + api.history(2) }.getOrNull()?.forEach { touched += it.item.id }
        runCatching { api.watchingMovies() }.getOrNull()?.forEach { touched += it.id }
        touched += prefs.startedAt().keys
        touched += prefs.playedAt().keys
        val checked = java.util.concurrent.ConcurrentHashMap(cache.checked)
        val t0 = now()
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        films.map { it.id }.filter { it !in touched && t0 - (checked[it] ?: 0L) > GOOD_RECHECK_MS }
            .map { id ->
                async {
                    gate.acquire()
                    try {
                        val info = runCatching { api.watching(id) }.getOrNull() ?: return@async
                        if ((info.videos + info.seasons.flatMap { it.episodes }).any { it.status == 1 || it.time > 0 }) touched += id
                        else checked[id] = t0
                    } finally { gate.release() }
                }
            }.awaitAll()
        goodWatchLock.withLock {
            touched += gone.value
            saveGoodWatch(GoodWatchCache(touched.toSet(), HashMap(checked)))
        }
        touched
    }

    private val goodWatchLock = kotlinx.coroutines.sync.Mutex()
    private fun goodWatchCache() =
        runCatching { cacheJson.decodeFromString(GoodWatchCache.serializer(), goodWatchFile.readText()) }.getOrDefault(GoodWatchCache())
    private fun saveGoodWatch(c: GoodWatchCache) {
        runCatching { goodWatchFile.writeText(cacheJson.encodeToString(GoodWatchCache.serializer(), c)) }
    }

    /** «Убрать из списка» / «Вернуть в список» on a «Лучшее за 2 года» card: local, for good. */
    suspend fun setGoodHidden(id: Long, hidden: Boolean) {
        prefs.setGoodHidden(id, hidden)
        android.util.Log.i("denopub", "good recent: ${if (hidden) "hidden" else "restored"} $id")
    }

    suspend fun goodHidden(): Set<Long> = prefs.goodHidden()

    suspend fun wishlist(): List<WishlistEntry> {
        val items = api.bookmarkItems(wishlistFolder()).items
        val seen = prefs.seenWishlistIds()
        // Newest bookmarks first is what the API returns; keep it. kino.pub can store a title twice
        // (R4): show it once (duplicate ids would also break the row's LazyRow keys).
        return items.distinctBy { it.id }.map { WishlistEntry(it, isNew = it.id !in seen) }
    }

    suspend fun markWishlistSeen(ids: Collection<Long>) = prefs.markWishlistSeen(ids)

    suspend fun addToWishlist(itemId: Long) = api.addBookmark(itemId, wishlistFolder())

    // ---------- Details / playback ----------

    /** The item with this TV's positions laid over kino.watch's (title card, player): local-first. */
    suspend fun item(id: Long): Item = overlayItem(api.item(id), positions.forItem(id))

    /**
     * /watching with this TV's positions laid over it (local-first). A local record older than
     * kino.watch's own change (watched on another device meanwhile) is dropped: kino.watch wins, and
     * the title card / player (no timestamps there) then follow kino.watch too.
     */
    private fun localOver(itemId: Long, info: WatchingInfo): WatchingInfo {
        val local = positions.forItem(itemId)
        if (local.isEmpty()) return info
        val updated = (info.videos.map { null to it } + info.seasons.flatMap { s -> s.episodes.map { s.number to it } })
            .associate { (s, v) -> (s to v.number) to v.updated }
        local.filter { p -> (updated[p.season to p.episode] ?: return@filter false).let { u -> !p.beats(u) } }.forEach { p ->
            android.util.Log.i("denopub", "positions: kino.watch is newer for ${p.label}, using it")
            positions.removeIfSame(p)
        }
        return overlayWatching(info, positions.forItem(itemId))
    }

    /** Resolves the media unit for a target within a full item. */
    fun video(item: Item, season: Int?, episode: Int): Video? =
        if (season == null) item.videos.firstOrNull { it.number == episode } ?: item.videos.firstOrNull()
        else item.seasons.firstOrNull { it.number == season }?.episodes?.firstOrNull { it.number == episode }

    /** The episode after (season, episode), crossing season boundaries. */
    fun nextOf(item: Item, season: Int?, episode: Int): Pair<Int?, Int>? {
        if (season == null) {
            return item.videos.firstOrNull { it.number == episode + 1 }?.let { null to it.number }
        }
        val flat = item.seasons.sortedBy { it.number }.flatMap { s -> s.episodes.sortedBy { it.number }.map { s.number to it.number } }
        val i = flat.indexOf(season to episode)
        return flat.getOrNull(i + 1)
    }

    // ---------- Progress: local first, then kino.watch, with an outbox for failures ----------

    // Every progress send (player and outbox) goes out one at a time, so an old one can't land last.
    private val sendLock = kotlinx.coroutines.sync.Mutex()
    private val flushLock = kotlinx.coroutines.sync.Mutex()
    @Volatile private var lastFlushTry = 0L

    /** Saved with a title's first local position, so its Continue card renders without kino.watch. */
    fun rememberTitle(item: Item) = positions.putTitle(localTitleOf(item))

    /** The player's save: written on the TV at once (no network), pending until [sendPosition]. */
    fun savePosition(itemId: Long, season: Int?, episode: Int, sec: Int, durationSec: Int = 0) {
        if (itemId in gone.value) unhide(itemId) // watching it again
        positions.put(LocalPosition(itemId, season, episode, sec, durationSec, now()))
    }

    /** Played to the end: the watched toggle, kept like a position until kino.watch takes it. */
    fun saveWatched(itemId: Long, season: Int?, episode: Int) {
        positions.put(LocalPosition(itemId, season, episode, 0, 0, now(), watched = true))
    }

    /**
     * Sends the current local record of one video (whatever is newest by now, not what the caller
     * saw). Failure leaves it pending — the outbox — and logs `marktime: queued`; success triggers
     * a flush of the rest. Returns whether kino.watch has it.
     */
    suspend fun sendPosition(itemId: Long, season: Int?, episode: Int): Boolean {
        val ok = sendLock.withLock { sendLocked(itemId, season, episode, flushing = false) }
        if (ok && positions.hasPending()) { if (scope == null) flushOutbox() else flushSoon() }
        return ok
    }

    private suspend fun sendLocked(itemId: Long, season: Int?, episode: Int, flushing: Boolean): Boolean {
        val p = positions.get(itemId, season, episode) ?: return true
        if (!p.pending) return true
        return try {
            if (p.watched) api.setWatched(itemId, true, season, episode) else api.markTime(itemId, episode, p.sec, season)
            positions.acked(p)
            if (flushing) android.util.Log.i("denopub", "marktime: flushed ${p.label}")
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("denopub", "marktime: queued ${p.label} (${e.message?.take(120)})")
            false
        }
    }

    /** Called after any successful kino.watch call: flush in the background, at most every 15 s. */
    fun flushSoon() {
        if (!positions.hasPending() || flushLock.isLocked || now() - lastFlushTry < FLUSH_GAP_MS) return
        val s = scope ?: return
        s.launch { flushOutbox() }
    }

    /**
     * Re-sends every unsent position, oldest first, until kino.watch accepts it. Before each one
     * asks /watching: if kino.watch changed that video after the local save (another device), the
     * local one is stale and dropped instead. Stops at the first failure (kino.watch still down).
     * Single-flight; a no-op with nothing pending. Runs on app start, Home load and after a success.
     */
    suspend fun flushOutbox() {
        if (!positions.hasPending()) return
        if (!flushLock.tryLock()) return
        try {
            lastFlushTry = now()
            for (queued in positions.pending()) {
                // Check and send under the send lock, on the record as it is now: the player may have
                // sent (and kino.watch stamped) it meanwhile — a stale snapshot then looked "older".
                val ok = sendLock.withLock {
                    val p = positions.get(queued.itemId, queued.season, queued.episode)?.takeIf { it.pending } ?: return@withLock true
                    val info = try { api.watching(p.itemId) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return@withLock false }
                    val v = if (p.season == null) info.videos.firstOrNull { it.number == p.episode }
                        else info.seasons.firstOrNull { it.number == p.season }?.episodes?.firstOrNull { it.number == p.episode }
                    if (v != null && !p.beats(v.updated)) {
                        android.util.Log.i("denopub", "marktime: dropped ${p.label} (kino.watch has a newer change)")
                        positions.removeIfSame(p)
                        return@withLock true
                    }
                    sendLocked(p.itemId, p.season, p.episode, flushing = true)
                }
                if (!ok) return
            }
        } finally {
            flushLock.unlock()
        }
    }

    // ---------- User actions (all written to kino.pub) ----------

    /** One episode (serial) or one part (movie). */
    // A manual watched/unwatched or a history clear supersedes whatever position the TV kept.
    suspend fun setEpisodeWatched(itemId: Long, season: Int?, episode: Int, watched: Boolean) {
        positions.remove(itemId, season, episode)
        api.setWatched(itemId, watched, season, episode)
    }

    suspend fun setSeasonWatched(itemId: Long, season: Int, watched: Boolean) {
        positions.removeItem(itemId, season)
        api.setWatched(itemId, watched, season, null)
    }

    /**
     * Whole title: every season of a serial, every part of a movie. Marking hides it at once ([gone]),
     * then patches the caches that would bring it back: home.json (R6 keeps previous Continue entries),
     * the «Лучшее» pool (6 h) and good-watch.json ("untouched" for 3 days).
     */
    suspend fun setItemWatched(item: Item, watched: Boolean) {
        if (watched) hiding(item.id) { writeItemWatched(item, true) } else { writeItemWatched(item, false); unhide(item.id) }
        patchWatched(item, watched)
    }

    /** A film finished in the player (its end, or «Завершить» on the credits): off the lists at once; the write is [saveWatched]'s. */
    suspend fun filmFinished(item: Item) {
        _gone.update { it + item.id }
        patchWatched(item, true)
    }

    private suspend fun patchWatched(item: Item, watched: Boolean) {
        goodWatchLock.withLock {
            val c = goodWatchCache()
            saveGoodWatch(if (watched) c.copy(touched = c.touched + item.id) else GoodWatchCache(c.touched - item.id, c.checked - item.id))
        }
        if (watched) {
            cacheLock.withLock {
                goodPool = goodPool?.filter { it.id != item.id }
                cachedHome()?.let { saveHome(it.withoutTitles(setOf(item.id))) }
            }
            if (item.isSerial) goneSerials += item.id
        }
        onTitleWatched(item.id, watched)
        android.util.Log.i("denopub", "watched: ${item.id} ${item.title.take(30)} ${if (watched) "marked, off the lists" else "un-marked"}")
    }

    /** From a Home card: hidden before the item itself is even read. */
    suspend fun markItemWatched(id: Long): Item = hiding(id) { item(id).also { setItemWatched(it, true) } }

    private suspend fun <T> hiding(id: Long, write: suspend () -> T): T {
        _gone.update { it + id }
        return try { write() } catch (e: Throwable) { unhide(id); throw e }
    }

    private suspend fun writeItemWatched(item: Item, watched: Boolean) {
        positions.removeItem(item.id)
        if (item.seasons.isNotEmpty()) item.seasons.forEach { api.setWatched(item.id, watched, it.number, null) }
        else item.videos.forEach { api.setWatched(item.id, watched, null, it.number) }
    }

    suspend fun isInWishlist(itemId: Long): Boolean =
        api.itemFolders(itemId).any { it.id == wishlistFolder() }

    /** Returns the new state. */
    suspend fun setWishlisted(itemId: Long, on: Boolean): Boolean {
        val folder = wishlistFolder()
        if (on) {
            if (api.itemFolders(itemId).none { it.id == folder }) api.addBookmark(itemId, folder)
            return true
        }
        // kino.pub can hold the same item in a folder more than once; remove until it's gone.
        // Logs "wishlist: <id> still in folder <f> after removal" if it never goes (R4 check).
        return removeUntilGone(itemId, folder, "wishlist")
    }

    /**
     * "Начал смотреть": serials → kino.pub "Я смотрю" subscription (shows up in Continue);
     * movies → a 1-second progress mark, which puts the movie into watching/movies.
     */
    suspend fun setWatching(item: Item, on: Boolean): Boolean {
        prefs.markStarted(item.id, on)
        if (on) unhide(item.id)
        if (item.isSerial) {
            val now = item.inWatchlist == true
            return if (now != on) api.toggleWatchlist(item.id) else now
        }
        val part = item.videos.firstOrNull()?.number ?: 1
        if (on) api.markTime(item.id, part, 1) else { positions.removeItem(item.id); api.clearHistory(item.id) }
        return on
    }

    /**
     * Is this title on Home's Continue row? Decides the title card's «Смотрю ✓» (OK removes) vs
     * «Начал смотреть» (OK adds), so it must agree with [continueWatching]. A serial with an old season
     * watched and a new one out (Sugar, 2026-12-22) is not on the row by itself: judging by "touched"
     * alone showed «Смотрю ✓» and left no way to add it. Serials without a subscription or a local
     * stamp (Foundation, R5) are looked up in the Continue row Home last loaded.
     */
    suspend fun isOnContinue(item: Item): Boolean {
        val videos = item.seasons.flatMap { it.episodes } + item.videos
        val finished = videos.isNotEmpty() && videos.all { it.watching?.status == 1 }
        val subscribed = item.isSerial && item.inWatchlist == true
        val stamped = item.id in prefs.startedAt() || item.id in prefs.playedAt()
        val on = when {
            subscribed -> true
            finished -> false
            stamped -> true
            item.isSerial -> withContext(Dispatchers.IO) { cachedHome() }?.continueWatching.orEmpty().any { it.itemId == item.id }
            else -> videos.any { v -> v.watching?.let { it.status == 1 || it.time > 0 } == true }
        }
        android.util.Log.i("denopub", "continue: card ${item.id} on=$on (in_watchlist=${item.inWatchlist} stamped=$stamped finished=$finished)")
        return on
    }

    /** Drop from Continue on kino.pub: clear history and unsubscribe a serial. */
    suspend fun removeFromContinue(itemId: Long) {
        prefs.markStarted(itemId, false)
        prefs.markPlayed(itemId, false)
        prefs.markRemoved(itemId)
        positions.removeItem(itemId)
        api.clearHistory(itemId)
        // [isOnContinue] reads the cached row before the next Home reload.
        cacheLock.withLock { cachedHome()?.let { h -> saveHome(h.copy(continueWatching = h.continueWatching.filter { it.itemId != itemId })) } }
        runCatching {
            val item = api.item(itemId)
            if (item.isSerial && item.inWatchlist == true) api.toggleWatchlist(itemId)
        }
    }

    suspend fun search(query: String, type: String?): List<Item> =
        // 3D releases are separate items (type "3D") the owner never wants: no 3D on the TV.
        api.search(query).items.filter { item ->
            val is3d = item.type.equals("3D", ignoreCase = true)
            if (is3d) android.util.Log.i("denopub", "search: hid 3D ${item.id} ${item.title}")
            !is3d && (type == null || matchesType(item, type))
        }

    private fun matchesType(item: Item, type: String) = when (type) {
        "serial" -> item.type in Item.SERIAL_TYPES
        "movie" -> item.type !in Item.SERIAL_TYPES
        else -> true
    }

    companion object {
        const val WISHLIST_TITLE = "Wishlist"
        private val WISHLIST_NAMES = setOf("wishlist", "хочу посмотреть", "посмотреть")
        /** A finished season with the next one out stays longer: seasons are a year or more apart. */
        private const val NEW_SEASON_MAX_AGE_MS = 730L * 24 * 3600 * 1000
        private const val UNSUBSCRIBED_MAX_AGE_MS = 120L * 24 * 3600 * 1000
        private const val FLUSH_GAP_MS = 15_000L
        /** Titles played here within this window are Continue candidates from local data alone. */
        internal const val LOCAL_CONTINUE_MS = 120L * 24 * 3600 * 1000
    }
}
