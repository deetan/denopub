package dev.dt.kinopub.system

/**
 * Decides when the paintings cover YouTube (owner 2026-12-18: paintings while YouTube plays music).
 *
 * We cannot see remote presses inside YouTube, so "idle" is read from its media session:
 * - a pause, a resume, a seek, or a switch to another video while the current one was far from its
 *   end counts as the owner using YouTube and restarts the timer;
 * - YouTube rolling on to the next video by itself (the previous one was near its end, or its length
 *   is unknown — live streams, ads) does not;
 * - the session briefly vanishing or buffering (seen for ~17 s around a video change) is tolerated
 *   for [graceMs]: it neither restarts the timer nor closes the paintings.
 * The paintings come up once YouTube has been playing for [timeoutMs] with no such activity, and go
 * away at once when YouTube pauses, and when its session is gone for longer than [graceMs].
 *
 * Pure logic: fed snapshots and a clock by [YoutubeWatch], unit-tested in `YoutubeIdleTest`.
 */
class YoutubeIdle(
    private val timeoutMs: () -> Long,
    private val graceMs: Long = 30_000,
) {
    enum class Action { SHOW, HIDE, NONE }

    enum class Kind { PLAYING, PAUSED, OTHER }

    /** One look at YouTube's session; [positionMs] already extrapolated to "now". */
    data class Snap(
        val kind: Kind,
        val positionMs: Long,
        val durationMs: Long, // <= 0 = unknown (live stream, ad)
        val title: String, // "" = not known yet (YouTube fills it ~20 s into a video)
        val buffering: Boolean = false,
    )

    var showing = false
        private set

    /** Why the last [update] restarted the timer or acted; for the `ytart:` log line. */
    var reason = ""
        private set

    private var lastActivity = 0L
    private var prev: Snap? = null
    private var prevAt = 0L
    private var lastTitled: Snap? = null // newest playing snapshot with a title
    private var goneSince: Long? = null
    private var tracking = false // false until YouTube is first seen playing (or after a long gap)

    fun update(now: Long, snap: Snap?): Action {
        reason = ""
        val playing = snap != null && snap.kind == Kind.PLAYING
        if (!playing) {
            val p = prev
            if (snap != null && snap.kind == Kind.PAUSED && p != null && p.kind == Kind.PLAYING) activity(now, "paused")
            if (goneSince == null) goneSince = now
            if (snap != null) { prev = snap; prevAt = now }
            // Under the paintings the remote cannot reach YouTube, so a pause came from elsewhere (Home,
            // a phone, "Are you still watching?"): show what happened at once.
            if (showing && snap != null && snap.kind == Kind.PAUSED) {
                showing = false; reason = "youtube paused"; return Action.HIDE
            }
            if (now - goneSince!! >= graceMs) {
                tracking = false
                lastTitled = null
                if (showing) { showing = false; reason = "youtube stopped"; return Action.HIDE }
            }
            return Action.NONE
        }
        snap!!
        goneSince = null
        if (!tracking) {
            tracking = true
            activity(now, "youtube playing")
        } else {
            val p = prev
            if (p != null && p.kind == Kind.PAUSED) activity(now, "resumed")
            else if (p != null && p.kind == Kind.PLAYING && !p.buffering && !snap.buffering &&
                p.title.isNotEmpty() && p.title == snap.title
            ) {
                val expected = p.positionMs + (now - prevAt)
                if (kotlin.math.abs(snap.positionMs - expected) > SEEK_MS) activity(now, "seek")
            }
            val last = lastTitled
            if (snap.title.isNotEmpty() && last != null && last.title != snap.title) {
                val nearEnd = last.durationMs <= 0 || last.positionMs >= last.durationMs - NEAR_END_MS
                if (!nearEnd) activity(now, "another video") else reason = "autoplay"
            }
        }
        if (snap.title.isNotEmpty()) lastTitled = snap
        prev = snap
        prevAt = now
        if (!showing && now - lastActivity >= timeoutMs()) {
            showing = true
            reason = "idle ${(now - lastActivity) / 1000}s"
            return Action.SHOW
        }
        return Action.NONE
    }

    /** The paintings were closed (a key, the screen going off): YouTube gets a full timeout again. */
    fun closed(now: Long, why: String) {
        showing = false
        activity(now, why)
    }

    private fun activity(now: Long, why: String) {
        lastActivity = now
        reason = why
    }

    companion object {
        const val SEEK_MS = 10_000L
        /** Ticks are 5 s apart, and YouTube's "up next" may cut a video a few seconds short. */
        const val NEAR_END_MS = 25_000L
    }
}
