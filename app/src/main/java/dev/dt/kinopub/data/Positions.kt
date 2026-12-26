package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.Video
import dev.dt.kinopub.data.api.WatchState
import dev.dt.kinopub.data.api.WatchingInfo
import dev.dt.kinopub.data.api.WatchingSeason
import dev.dt.kinopub.data.api.WatchingVideo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The last position this TV saved for one video (a movie part, or season + episode). [pending] =
 * kino.watch has not accepted it yet: these records are the marktime outbox (latest per video by
 * construction). [watched] = played to the end (the watched toggle, also sent through the outbox).
 */
@Serializable
data class LocalPosition(
    val itemId: Long,
    val season: Int? = null,
    val episode: Int,
    val sec: Int,
    val durationSec: Int = 0,
    val atMs: Long,
    val pending: Boolean = true,
    val watched: Boolean = false,
    /** When kino.watch accepted it (0 = not yet): kino.watch stamps `updated` on receipt, after [atMs]. */
    val ackMs: Long = 0,
) {
    val key: String get() = key(itemId, season, episode)
    val label: String get() = "$itemId s${season ?: 0}e$episode t=$sec" + if (watched) " watched" else ""

    companion object {
        fun key(itemId: Long, season: Int?, episode: Int) = "$itemId:${season ?: 0}:$episode"
    }
}

/** One video of a [LocalTitle]: season (null for movie parts), number, length. */
@Serializable
data class LocalVideo(val season: Int? = null, val number: Int, val duration: Int = 0)

/**
 * What a Continue card needs to render without kino.watch: saved when a title is played here, so
 * Continue still works while kino.watch is down (owner, 2026-12-13).
 */
@Serializable
data class LocalTitle(
    val itemId: Long,
    val title: String,
    val poster: String? = null,
    val isSerial: Boolean = false,
    val videos: List<LocalVideo> = emptyList(),
)

@Serializable
private data class PositionFile(val positions: List<LocalPosition> = emptyList(), val titles: List<LocalTitle> = emptyList())

/**
 * Viewing progress, local-first (owner, 2026-12-13: «мы должны запоминать у себя позицию просмотра…
 * а Киноватч это будет только бэкап»). The TV's record is read first on every resume and for the
 * Continue cards; kino.watch is the backup every save is mirrored to (the outbox), and fills gaps
 * (no local record, or kino.watch changed later — another device). In memory with a synchronous
 * write-through to [file], so a Home reload right after Back already sees the new spot and a process
 * killed right after leaving the player keeps it.
 */
class PositionStore(private val file: java.io.File, private val now: () -> Long) {
    private val json = Json { ignoreUnknownKeys = true }
    private val map = LinkedHashMap<String, LocalPosition>()
    private val titles = LinkedHashMap<Long, LocalTitle>()

    init {
        if (file.exists()) runCatching { json.decodeFromString(PositionFile.serializer(), file.readText()) }
            .onFailure { log("positions: could not read ${file.name}: ${it.message?.take(160)}") }
            .getOrNull()?.let { f ->
                f.positions.forEach { map[it.key] = it }
                f.titles.forEach { titles[it.itemId] = it }
            }
        log("positions: ${map.size} records, ${map.values.count { it.pending }} pending, ${titles.size} titles")
    }

    private fun log(msg: String) { runCatching { android.util.Log.i("denopub", msg) } } // JVM tests: no Log

    @Synchronized fun get(itemId: Long, season: Int?, episode: Int): LocalPosition? = map[LocalPosition.key(itemId, season, episode)]
    @Synchronized fun forItem(itemId: Long): List<LocalPosition> = map.values.filter { it.itemId == itemId }
    @Synchronized fun all(): List<LocalPosition> = map.values.toList()
    @Synchronized fun pending(): List<LocalPosition> = map.values.filter { it.pending }.sortedBy { it.atMs }
    @Synchronized fun hasPending(): Boolean = map.values.any { it.pending }
    @Synchronized fun title(itemId: Long): LocalTitle? = titles[itemId]
    /** Newest local save per title. */
    @Synchronized fun lastAt(): Map<Long, Long> = map.values.groupBy { it.itemId }.mapValues { (_, l) -> l.maxOf { it.atMs } }

    @Synchronized fun put(p: LocalPosition): LocalPosition {
        map.remove(p.key)
        map[p.key] = p
        prune()
        persist()
        return p
    }

    @Synchronized fun putTitle(t: LocalTitle) {
        if (titles[t.itemId] == t) return
        titles.remove(t.itemId)
        titles[t.itemId] = t
        persist()
    }

    /** kino.watch accepted [sent]: no longer pending, unless a newer save replaced it meanwhile. */
    @Synchronized fun acked(sent: LocalPosition) {
        val cur = map[sent.key] ?: return
        if (cur.atMs != sent.atMs || !cur.pending) return
        map[sent.key] = cur.copy(pending = false, ackMs = now())
        persist()
    }

    @Synchronized fun remove(itemId: Long, season: Int?, episode: Int) {
        if (map.remove(LocalPosition.key(itemId, season, episode)) != null) persist()
    }

    /** Only [p] itself: a newer save of the same video stays. */
    @Synchronized fun removeIfSame(p: LocalPosition) {
        if (map[p.key]?.atMs == p.atMs) { map.remove(p.key); persist() }
    }

    @Synchronized fun removeItem(itemId: Long, season: Int? = null) {
        if (map.values.removeAll { it.itemId == itemId && (season == null || it.season == season) }) persist()
    }

    private fun prune() {
        val cut = now() - KEEP_MS
        map.values.removeAll { !it.pending && it.atMs < cut }
        while (map.size > MAX_RECORDS) map.remove(map.keys.first())
        // Titles without positions go only when there are many (a title is saved before its first position).
        if (titles.size > MAX_TITLES) {
            val live = map.values.map { it.itemId }.toSet()
            titles.keys.retainAll(live)
        }
    }

    private fun persist() {
        runCatching {
            val tmp = java.io.File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(PositionFile.serializer(), PositionFile(map.values.toList(), titles.values.toList())))
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        }.onFailure { log("positions: could not write ${file.name}: ${it.message?.take(160)}") }
    }

    companion object {
        const val KEEP_MS = 365L * 24 * 3600 * 1000 // sent records; unsent ones stay until sent
        const val MAX_RECORDS = 2000
        const val MAX_TITLES = 400
    }
}

/**
 * The local record wins unless kino.watch changed that video later ([updatedSec], unix seconds;
 * another device). kino.watch with no timestamp: local wins. kino.watch stamps our own marktime on
 * receipt, so for a sent record "later" means after it was accepted ([LocalPosition.ackMs]), and the
 * TV's clock may lag kino.watch's: only a change more than [CLOCK_SLACK_MS] later counts (first TV
 * run 2026-12-13 dropped live saves of the film being watched without it).
 */
internal fun LocalPosition.beats(updatedSec: Long?): Boolean =
    updatedSec == null || updatedSec * 1000 <= maxOf(atMs, ackMs) + CLOCK_SLACK_MS

internal const val CLOCK_SLACK_MS = 120_000L

private fun LocalPosition.applyTo(v: WatchingVideo): WatchingVideo =
    v.copy(time = if (watched) 0 else sec, status = if (watched) 1 else 0, updated = atMs / 1000,
        duration = v.duration.takeIf { it > 0 } ?: durationSec)

/** /watching with this TV's positions laid over it where they are newer (pure). */
internal fun overlayWatching(info: WatchingInfo, local: List<LocalPosition>): WatchingInfo {
    if (local.isEmpty()) return info
    fun patch(season: Int?, v: WatchingVideo): WatchingVideo {
        val p = local.firstOrNull { it.season == season && it.episode == v.number } ?: return v
        return if (p.beats(v.updated)) p.applyTo(v) else v
    }
    return info.copy(
        videos = info.videos.map { patch(null, it) },
        seasons = info.seasons.map { s -> s.copy(episodes = s.episodes.map { patch(s.number, it) }) },
    )
}

/** An item (title card, player) with this TV's positions laid over it (pure). The item has no timestamps: local wins. */
internal fun overlayItem(item: Item, local: List<LocalPosition>): Item {
    if (local.isEmpty()) return item
    fun patch(season: Int?, v: Video): Video {
        val p = local.firstOrNull { it.season == season && it.episode == v.number } ?: return v
        return v.copy(
            watching = WatchState(status = if (p.watched) 1 else 0, time = if (p.watched) 0 else p.sec),
            watched = if (p.watched) 1 else 0,
        )
    }
    return item.copy(
        videos = item.videos.map { patch(null, it) },
        seasons = item.seasons.map { s -> s.copy(episodes = s.episodes.map { patch(s.number, it) }) },
    )
}

/** The title's metadata saved for offline Continue. */
internal fun localTitleOf(item: Item): LocalTitle = LocalTitle(
    itemId = item.id, title = item.title,
    poster = item.posters?.wide ?: item.posters?.big ?: item.posters?.medium,
    isSerial = item.isSerial,
    videos = if (item.seasons.isNotEmpty()) item.seasons.flatMap { s -> s.episodes.map { LocalVideo(s.number, it.number, it.duration) } }
        else item.videos.map { LocalVideo(null, it.number, it.duration) },
)

/**
 * A Continue card from this TV alone (kino.watch down): the title's saved metadata with the local
 * positions as its progress, through the same [resumeEntry] rule (pure). Null if nothing is left to
 * resume (finished) or the title has no metadata.
 */
internal fun localEntry(t: LocalTitle, local: List<LocalPosition>, isKids: Boolean = false): ContinueEntry? {
    if (local.isEmpty() || t.videos.isEmpty()) return null
    fun wv(v: LocalVideo, i: Int) = WatchingVideo(id = i.toLong(), number = v.number, duration = v.duration)
    val info = if (t.isSerial || t.videos.any { it.season != null })
        WatchingInfo(id = t.itemId, seasons = t.videos.withIndex().groupBy { it.value.season ?: 1 }.toSortedMap().map { (s, vs) ->
            WatchingSeason(number = s, episodes = vs.map { (i, v) -> wv(v, i) })
        })
    else WatchingInfo(id = t.itemId, videos = t.videos.mapIndexed { i, v -> wv(v, i) })
    val item = Item(id = t.itemId, title = t.title, type = if (t.isSerial) "serial" else "movie",
        posters = t.poster?.let { dev.dt.kinopub.data.api.Posters(wide = it) })
    return resumeEntry(item, overlayWatching(info, local), 0, explicit = true)
        ?.copy(poster = t.poster, isKids = isKids, lastActivityMs = local.maxOf { it.atMs })
}

/**
 * A Continue card built earlier (home.json, or kept for a failed /watching check, R6) brought up to
 * this TV's positions saved after it was built (pure). Null = finished here since (drop the card).
 */
internal fun overlayEntry(e: ContinueEntry, local: List<LocalPosition>, title: LocalTitle?): ContinueEntry? {
    val newest = local.maxByOrNull { it.atMs } ?: return e
    if (newest.atMs <= e.lastActivityMs) return e
    if (title != null) {
        // Local positions do not know what was watched elsewhere or long ago: count from the card, not from them.
        val doneSince = local.count { it.watched && it.atMs > e.lastActivityMs }
        return localEntry(title, local, e.isKids)?.copy(newEpisodes = e.newEpisodes,
            remainingEpisodes = if (e.isSerial) (e.remainingEpisodes - doneSince).coerceAtLeast(1) else 0, title = e.title, poster = e.poster ?: title.poster)
    }
    if (newest.watched) return e
    val sameVideo = newest.season == e.target.season && newest.episode == e.target.episode
    return e.copy(
        target = ResumeTarget(e.itemId, newest.season, newest.episode, newest.sec),
        durationSec = newest.durationSec.takeIf { it > 0 } ?: if (sameVideo) e.durationSec else 0,
        lastActivityMs = newest.atMs,
    )
}
