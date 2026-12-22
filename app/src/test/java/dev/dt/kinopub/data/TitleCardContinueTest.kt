package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.Season
import dev.dt.kinopub.data.api.Video
import dev.dt.kinopub.data.api.WatchState
import dev.dt.kinopub.data.api.WatchingInfo
import dev.dt.kinopub.data.api.WatchingSeason
import dev.dt.kinopub.data.api.WatchingSerial
import dev.dt.kinopub.data.api.WatchingVideo
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The title card's «Смотрю ✓» / «Начал смотреть» must agree with Home's Continue row (R3; Sugar, 2026-12-22). */
class TitleCardContinueTest {
    @get:Rule val tmp = TemporaryFolder()
    private val api = FakeKinopub()
    private val prefs = FakePrefs()
    private val repo by lazy { Repository(api, prefs, tmp.root) { NOW_MS } }

    /** Seasons of (status, time) episodes, the same progress in /items and /watching. */
    private fun serial(id: Long, vararg seasons: List<Pair<Int, Int>>) {
        api.items[id] = serialItem(id).copy(seasons = seasons.mapIndexed { s, eps ->
            Season(number = s + 1, episodes = eps.mapIndexed { i, (st, t) -> Video(id = i + 1L, number = i + 1, watching = WatchState(status = st, time = t)) })
        })
        api.watchingInfo[id] = WatchingInfo(id = id, seasons = seasons.mapIndexed { s, eps ->
            WatchingSeason(number = s + 1, episodes = eps.mapIndexed { i, (st, t) ->
                WatchingVideo(id = i + 1L, number = i + 1, time = t, duration = 2400, status = st, updated = NOW_MS / 1000 - 3600)
            })
        })
    }
    /** Season 1 watched, season 2 out and untouched, not subscribed, in no kino.pub list. */
    private fun sugar() = serial(700, listOf(1 to 0, 1 to 0), listOf(-1 to 0, -1 to 0))

    @Test fun R3_oldSeasonWatchedNewOneOut_canBeStartedFromTheCard() = runTest {
        sugar()
        assertTrue(repo.continueWatching().isEmpty())
        assertFalse(repo.isOnContinue(api.item(700)))

        repo.setWatching(api.item(700), true)

        assertEquals(1, api.toggleCalls.get())
        assertTrue(repo.isOnContinue(api.item(700)))
        val e = repo.continueWatching().single()
        assertEquals(700L, e.itemId)
        assertEquals(2 to 1, e.target.season to e.target.episode)
    }

    @Test fun halfWatchedUnsubscribedSerialOnTheRow_isWatching_andRemovable() = runTest {
        // Foundation (R5): on the row without a subscription, so the card must offer removal.
        serial(74386, listOf(1 to 0, 0 to 600))
        api.serials = listOf(WatchingSerial(74386, "Foundation", "serial"))
        assertEquals(1, repo.home().continueWatching.size)
        assertTrue(repo.isOnContinue(api.item(74386)))

        repo.removeFromContinue(74386)
        assertFalse(repo.isOnContinue(api.item(74386)))
    }

    @Test fun filmInProgress_isWatching_finishedOrUntouchedIsNot() = runTest {
        fun film(status: Int, time: Int) = Item(id = 1, title = "Film", type = "movie", videos = listOf(Video(id = 1, number = 1, watching = WatchState(status = status, time = time))))
        assertTrue(repo.isOnContinue(film(0, 600)))
        assertFalse(repo.isOnContinue(film(-1, 0)))
        assertFalse(repo.isOnContinue(film(1, 0)))
        prefs.started[1] = NOW_MS // «Начал смотреть» with zero progress is on the row (R3)
        assertTrue(repo.isOnContinue(film(-1, 0)))
    }
}
