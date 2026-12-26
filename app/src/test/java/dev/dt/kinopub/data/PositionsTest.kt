package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.Season
import dev.dt.kinopub.data.api.Video
import dev.dt.kinopub.data.api.WatchState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Local-first progress (owner, 2026-12-13: «Фуриоса» resumed from an old spot after kino.watch
 * answered 502 to every marktime): the TV's position is read first, kino.watch is the backup it is
 * mirrored to through the outbox, and fills gaps / wins when it changed later.
 */
class PositionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val api = FakeKinopub()
    private val prefs = FakePrefs()
    private var clock = NOW_MS
    private val repo by lazy { Repository(api, prefs, tmp.root) { clock } }

    /** A one-part film whose kino.watch copy says 600 s, changed [updatedMs]. */
    private fun furiosa(updatedMs: Long = NOW_MS - DAY_MS): Item {
        val item = Item(id = 102502, title = "Фуриоса", type = "movie",
            videos = listOf(Video(id = 1, number = 1, duration = 8880, watching = WatchState(status = 0, time = 600))))
        api.items[item.id] = item
        api.movies = api.movies + dev.dt.kinopub.data.api.WatchingMovie(item.id, item.title, item.type)
        api.watchingInfo[item.id] = moviePart(status = 0, time = 600, updatedSec = updatedMs / 1000)
        return item
    }

    // ---------- outbox ----------

    @Test fun failedMarktime_isQueued_thenFlushedOnNextSuccess() = runTest {
        furiosa()
        api.markTimeFails = true
        repo.savePosition(102502, null, 1, 780, 8880)
        assertFalse(repo.sendPosition(102502, null, 1))
        assertTrue(repo.positions.get(102502, null, 1)!!.pending)
        assertTrue(api.marks.isEmpty())

        // kino.watch is back: the next progress write of another title succeeds and flushes the queue.
        api.markTimeFails = false
        clock += 60_000
        api.items[7] = movieItem(7); api.watchingInfo[7] = moviePart(0, 100)
        repo.savePosition(7, null, 1, 120)
        assertTrue(repo.sendPosition(7, null, 1))

        assertEquals(listOf("7 s0e1 t=120", "102502 s0e1 t=780"), api.marks.toList())
        assertFalse(repo.positions.hasPending())
    }

    @Test fun outbox_keepsOnlyTheLatestPerVideo_andFlushesOnHomeLoad() = runTest {
        furiosa()
        api.markTimeFails = true
        listOf(300, 480, 780).forEach { sec ->
            clock += 30_000
            repo.savePosition(102502, null, 1, sec)
            repo.sendPosition(102502, null, 1)
        }
        assertEquals(1, repo.positions.pending().size)
        api.markTimeFails = false
        repo.home()
        assertEquals(listOf("102502 s0e1 t=780"), api.marks.toList())
    }

    @Test fun outbox_neverResendsAStalePositionOverANewerRemoteOne() = runTest {
        furiosa(updatedMs = NOW_MS - DAY_MS)
        api.markTimeFails = true
        repo.savePosition(102502, null, 1, 780)
        repo.sendPosition(102502, null, 1)
        // Meanwhile watched further on another device: kino.watch changed after the local save.
        api.watchingInfo[102502] = moviePart(status = 0, time = 5000, updatedSec = (NOW_MS + 3_600_000) / 1000)
        api.markTimeFails = false
        repo.flushOutbox()
        assertTrue(api.marks.isEmpty())
        assertNull(repo.positions.get(102502, null, 1))
    }

    /** First TV run: the TV clock lags kino.watch's, its stamp of our own last save looked "newer". */
    @Test fun outbox_aSlightlyLaterRemoteStamp_isClockSkew_notAnotherDevice() = runTest {
        furiosa(updatedMs = NOW_MS - DAY_MS)
        api.markTimeFails = true
        repo.savePosition(102502, null, 1, 780)
        repo.sendPosition(102502, null, 1)
        api.watchingInfo[102502] = moviePart(status = 0, time = 700, updatedSec = (NOW_MS + 30_000) / 1000)
        api.markTimeFails = false
        repo.flushOutbox()
        assertEquals(listOf("102502 s0e1 t=780"), api.marks.toList())
    }

    @Test fun endOfEpisodeWatched_goesThroughTheOutbox() = runTest {
        api.markTimeFails = true
        repo.saveWatched(5, 1, 3)
        assertFalse(repo.sendPosition(5, 1, 3))
        api.markTimeFails = false
        repo.flushOutbox()
        assertEquals(listOf("5 s1e3 watched"), api.marks.toList())
    }

    // ---------- resume: local first, kino.watch fills gaps / wins when newer ----------

    @Test fun localFirst_titleCardAndPlayerResumeFromTheLocalPosition() = runTest {
        furiosa()
        repo.savePosition(102502, null, 1, 780, 8880)
        repo.positions.acked(repo.positions.get(102502, null, 1)!!) // even once kino.watch has it
        assertEquals(780, repo.item(102502).videos.single().watching!!.time)
    }

    @Test fun localNewerThanServer_winsOnContinue() = runTest {
        furiosa(updatedMs = NOW_MS - DAY_MS)
        clock = NOW_MS
        repo.savePosition(102502, null, 1, 780, 8880)
        val e = repo.continueWatching().single()
        assertEquals(780, e.target.startSec)
        assertEquals(NOW_MS, e.lastActivityMs)
    }

    @Test fun serverNewerThanLocal_winsOnContinueAndTitleCard() = runTest {
        clock = NOW_MS - 2 * DAY_MS
        furiosa(updatedMs = NOW_MS - DAY_MS)
        repo.savePosition(102502, null, 1, 300)
        clock = NOW_MS
        assertEquals(600, repo.continueWatching().single().target.startSec)
        // The superseded local record is gone, so the title card follows kino.watch too.
        assertEquals(600, repo.item(102502).videos.single().watching!!.time)
    }

    @Test fun sentRecord_staysPrimary_whenKinoWatchStampsItsOwnReceipt() = runTest {
        furiosa(updatedMs = NOW_MS - DAY_MS)
        clock = NOW_MS + 400
        repo.savePosition(102502, null, 1, 780, 8880)
        clock += 1_000 // the send takes a moment; kino.watch stamps `updated` on receipt, after the save
        assertTrue(repo.sendPosition(102502, null, 1))
        api.watchingInfo[102502] = moviePart(status = 0, time = 780, updatedSec = (NOW_MS + 900) / 1000)
        assertEquals(780, repo.continueWatching().single().target.startSec)
        assertTrue(repo.positions.get(102502, null, 1) != null) // not dropped as "kino.watch is newer"
    }

    @Test fun noLocalRecord_kinoWatchFillsTheGap() = runTest {
        furiosa()
        assertEquals(600, repo.continueWatching().single().target.startSec)
        assertEquals(600, repo.item(102502).videos.single().watching!!.time)
    }

    // ---------- Continue while kino.watch fails ----------

    /** The reported bug: /watching 502s for the title, R6 keeps its old card — it must show the new spot. */
    @Test fun keptCardForAFailedCheck_showsTheLocalPosition() = runTest {
        val item = furiosa()
        repo.home() // home.json now has Фуриоса at 600 s
        clock += 3_600_000
        repo.rememberTitle(item)
        repo.savePosition(102502, null, 1, 780, 8880)
        api.watchingFailIds = setOf(102502L)
        api.items[9] = movieItem(9); api.movies = api.movies + dev.dt.kinopub.data.api.WatchingMovie(9, "Movie 9", "movie")
        api.watchingInfo[9] = moviePart(0, 100, updatedSec = (NOW_MS - 5 * DAY_MS) / 1000)

        val list = repo.continueWatching()

        assertEquals(listOf(102502L, 9L), list.map { it.itemId })
        assertEquals(780, list.first().target.startSec)
    }

    @Test fun kinoWatchOffline_continueIsBuiltFromLocalPositions() = runTest {
        val serial = Item(id = 300, title = "Андор", type = "serial", seasons = listOf(Season(number = 1, episodes = listOf(
            Video(id = 1, number = 1, duration = 2400), Video(id = 2, number = 2, duration = 2400), Video(id = 3, number = 3, duration = 2400)))))
        repo.rememberTitle(serial)
        repo.saveWatched(300, 1, 1)
        clock += 60_000
        repo.savePosition(300, 1, 2, 900, 2400)
        api.offline = true

        val h = repo.home()

        val e = h.continueWatching.single()
        assertEquals("Андор", e.title)
        assertEquals(1, e.target.season)
        assertEquals(2, e.target.episode)
        assertEquals(900, e.target.startSec)
    }

    @Test fun watchedLocally_continueAdvancesToTheNextEpisode_evenIfTheToggleFailed() = runTest {
        api.addSubscribedSerial(400) // kino.watch: E1 watched, E2 untouched
        api.watchingInfo[400] = serialSeason(1 to 2400, -1 to 0, -1 to 0, updatedSec = (NOW_MS - DAY_MS) / 1000)
        api.markTimeFails = true
        repo.saveWatched(400, 1, 2)
        repo.sendPosition(400, 1, 2)
        val e = repo.continueWatching().single()
        assertEquals(3, e.target.episode)
    }

    /** The Pitt, 2026-12-26: season 1 watched long ago (not in local positions) was counted as ahead: 30, not 15. */
    @Test
    fun overlayEntry_countsEpisodesAheadFromKinoWatch_notFromLocalPositionsAlone() {
        val title = LocalTitle(7, "The Pitt", null, true, (1..2).flatMap { s -> (1..15).map { LocalVideo(s, it, 3000) } })
        val card = ContinueEntry(7, "The Pitt", null, true, ResumeTarget(7, 2, 1, 0), 3000, 0, remainingEpisodes = 15, lastActivityMs = 1_000)
        val playing = LocalPosition(7, 2, 1, sec = 450, durationSec = 3000, atMs = 1_500)
        assertEquals(15, overlayEntry(card, listOf(playing), title)!!.remainingEpisodes)
        val next = overlayEntry(card, listOf(playing.copy(sec = 3000, watched = true)), title)!!
        assertEquals(14, next.remainingEpisodes)
        assertEquals(2, next.target.episode)
    }
}
