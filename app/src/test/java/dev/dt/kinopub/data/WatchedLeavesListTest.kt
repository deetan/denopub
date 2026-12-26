package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.Video
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** «Отметить просмотренным» takes the title off Continue and «Лучшее за 2 года» at once (owner, 2026-12-26). */
class WatchedLeavesListTest {
    @get:Rule val tmp = TemporaryFolder()
    private val api = FakeKinopub()
    private fun repo() = Repository(api, FakePrefs(), tmp.root) { NOW_MS }

    private fun film(id: Long) = Item(id = id, title = "Film $id", type = "movie", year = 2025, imdbRating = 8.0, imdbVotes = 5000,
        videos = listOf(Video(id = id, number = 1)))

    /** 1 and 2 half-watched; 10 and 11 untouched in the «Лучшее» pool. */
    private suspend fun loaded(): Repository {
        api.addMovieInProgress(1); api.addMovieInProgress(2)
        api.items[1] = film(1); api.items[2] = film(2); api.items[10] = film(10); api.items[11] = film(11)
        api.catalog = listOf(film(10), film(11))
        return repo().also { it.refreshGoodPool(); it.home() }
    }

    @Test fun watchedFilm_leavesTheCachedContinueRow_evenWhenItsCheckFails() = runTest {
        val r = loaded()
        r.setItemWatched(r.item(1), true)
        assertEquals(listOf(2L), r.cachedHome()!!.continueWatching.map { it.itemId }) // before any reload
        api.watchingFailIds = setOf(1L) // R6 keeps previous entries: must not bring it back
        assertEquals(listOf(2L), repo().home().continueWatching.map { it.itemId })
    }

    @Test fun watchedFilm_leavesTheBestPool_andStaysOutAfterRestart() = runTest {
        val r = loaded()
        assertEquals(listOf(10L, 11L), r.refreshGoodPool().map { it.id }.sorted())
        r.setItemWatched(r.item(10), true)
        assertEquals(listOf(11L), r.refreshGoodPool().map { it.id })
        assertEquals(listOf(11L), r.home().goodRecent.map { it.id })
        // A new launch reloads the pool; "untouched" was cached for 3 days.
        assertEquals(listOf(11L), repo().refreshGoodPool().map { it.id })
    }

    @Test fun failedWrite_bringsTheFilmBack() = runTest {
        val r = loaded()
        api.markTimeFails = true
        assertTrue(runCatching { r.setItemWatched(r.item(1), true) }.isFailure)
        assertTrue(r.gone.value.isEmpty())
        assertEquals(setOf(1L, 2L), r.cachedHome()!!.continueWatching.map { it.itemId }.toSet())
    }

    @Test fun hiddenBeforeKinoWatchAnswers_andShownAgainWhenUnmarked() = runTest {
        val r = loaded()
        var during = emptySet<Long>()
        api.onSetWatched = { during = r.gone.value }
        r.setItemWatched(r.item(10), true)
        assertEquals(setOf(10L), during)
        r.setItemWatched(r.item(10), false)
        assertTrue(r.gone.value.isEmpty())
        assertEquals(listOf(10L, 11L), repo().refreshGoodPool().map { it.id }.sorted())
    }

    @Test fun watchedSerial_comesBackWithNewEpisodes() = runTest {
        api.addSubscribedSerial(3)
        api.items[3] = serialItem(3).copy(seasons = listOf(dev.dt.kinopub.data.api.Season(number = 1)))
        val r = repo(); r.home()
        r.setItemWatched(r.item(3), true)
        api.watchingInfo[3] = serialSeason(1 to 2400, 1 to 2400)
        assertTrue(r.home().continueWatching.isEmpty())
        api.watchingInfo[3] = serialSeason(1 to 2400, 1 to 2400, -1 to 0)
        assertEquals(listOf(3L), r.home().continueWatching.map { it.itemId })
        assertTrue(r.gone.value.isEmpty())
    }
}

/** Focus when a card leaves Home: next in the row, previous, rows below, rows above. */
class CardAfterRemovalTest {
    private val rows = listOf(listOf("a1" to 1L, "a2" to 2L, "a3" to 3L), listOf("b4" to 4L), listOf("c1" to 1L, "c5" to 5L))
    @Test fun nextThenPrevious() {
        assertEquals("a2", cardAfterRemoval(rows, "a1", setOf(1)))
        assertEquals("a2", cardAfterRemoval(rows, "a3", setOf(3)))
        assertEquals("a1", cardAfterRemoval(rows, "a3", setOf(2, 3)))
    }
    @Test fun emptiedRow_goesBelowThenAbove() {
        assertEquals("c1", cardAfterRemoval(rows, "b4", setOf(4)))
        assertEquals("b4", cardAfterRemoval(rows, "c5", setOf(1, 2, 3, 5)))
    }
    @Test fun cardThatStays_keepsFocus_unknownIsNull() {
        assertEquals("a2", cardAfterRemoval(rows, "a2", setOf(1)))
        assertEquals(null, cardAfterRemoval(rows, "s:sport", setOf(1)))
    }
}

/** Which left serials come back to Continue (owner, 2026-12-26). */
class NewSeasonWaitingTest {
    /** Episodes per season as (status, time). */
    private fun w(vararg seasons: List<Pair<Int, Int>>) = ArchWatching(seasons.flatMapIndexed { s, eps -> eps.mapIndexed { i, (st, t) -> ArchVideo(s + 1, i + 1, st, t) } })
    private val done = 1 to 0; private val no = -1 to 0; private val half = 0 to 600

    @Test fun rule() {
        assertTrue("The Pitt", w(listOf(done, done), listOf(no, no)).newSeasonWaiting())
        assertTrue("Foundation", w(listOf(done, done), listOf(done, done), listOf(half, no)).newSeasonWaiting())
        assertEquals("Wednesday", false, w(listOf(half, no), listOf(no, no)).newSeasonWaiting())
        assertEquals("Andor", false, w(listOf(done, done), listOf(done, done)).newSeasonWaiting())
        assertEquals("left mid-season 1", false, w(listOf(done, no), listOf(no)).newSeasonWaiting())
    }
}
