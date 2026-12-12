package dev.dt.kinopub.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Regression guards R4 (a wishlist removal sticks) and R6 (Home keeps its rows when a load fails),
 * and where they meet: an empty row is the truth, a failed load is not.
 */
class HomeGuardsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val api = FakeKinopub()
    private val prefs = FakePrefs()
    private fun repo() = Repository(api, prefs, tmp.root) { NOW_MS }

    private fun wish(vararg ids: Long) = ids.forEach { id ->
        api.items.putIfAbsent(id, movieItem(id, "Wish $id"))
        api.bookmarks.getValue(WISHLIST_FOLDER) += id
    }

    private fun fullHome() {
        api.addMovieInProgress(1, "Dune")
        api.addSubscribedSerial(2, "Foundation")
        wish(10, 11)
        api.fresh = listOf(movieItem(20)); api.hot = listOf(movieItem(30))
    }

    // ---------- R4 ----------

    @Test fun R4_removalWithDuplicateEntries_removesEveryCopy() = runTest {
        wish(5, 5, 6) // kino.pub stored Formula 1 twice
        val stillOn = repo().setWishlisted(5, on = false)
        assertFalse(stillOn)
        assertEquals(2, api.removeCalls.get())
        assertEquals(listOf(6L), api.bookmarks.getValue(WISHLIST_FOLDER).toList())
        assertEquals(listOf(6L), repo().home().wishlist.map { it.item.id })
    }

    @Test fun R4_duplicateBookmarks_showOnceInTheRow() = runTest {
        wish(5, 6, 5)
        assertEquals(listOf(5L, 6L), repo().wishlist().map { it.item.id })
    }

    @Test fun R4_removingTheLastWishlistItem_homeRowStaysEmpty() = runTest {
        wish(5)
        val repo = repo()
        assertEquals(1, repo.home().wishlist.size)
        repo.setWishlisted(5, on = false)
        assertEquals(emptyList<WishlistEntry>(), repo.home().wishlist)
        // …and after the next launch, from the on-disk cache too.
        assertEquals(emptyList<WishlistEntry>(), repo().cachedHome()!!.wishlist)
    }

    @Test fun R4_removingTheLastContinueItem_homeRowStaysEmpty() = runTest {
        api.addMovieInProgress(1, "Dune")
        val repo = repo()
        assertEquals(1, repo.home().continueWatching.size)
        // «Убрать из «Продолжить»»: kino.pub no longer lists it, its progress is gone.
        api.movies = emptyList(); api.watchingInfo.remove(1L)
        repo.removeFromContinue(1)
        assertEquals(emptyList<ContinueEntry>(), repo.home().continueWatching)
    }

    // ---------- R6 ----------

    @Test fun R6_launchWithNoNetwork_keepsEveryRow() = runTest {
        fullHome()
        val before = repo().home()
        assertEquals(2, before.continueWatching.size)
        api.offline = true // sleeping Chromecast
        val after = repo().home() // fresh instance: a new launch reading home.json
        assertEquals(before, after)
        assertEquals(before, repo().cachedHome())
    }

    @Test fun R6_everyContinueCheckFails_keepsTheContinueRow() = runTest {
        fullHome()
        val before = repo().home()
        api.watchingFails = true // lists answer, every /watching?id= times out → would be an empty row
        val after = repo().home()
        assertEquals(before.continueWatching, after.continueWatching)
        assertTrue(after.continueWatching.isNotEmpty())
    }

    @Test fun R6_partialFailureKeepsPreviousEntries() = runTest {
        // kino.pub 502 to 37 of 38 /watching checks: the one title left replaced the whole row.
        (1L..5L).forEach { api.addMovieInProgress(it, "M$it", updatedMs = NOW_MS - it * DAY_MS) }
        val before = repo().home()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), before.continueWatching.map { it.itemId })
        api.addMovieInProgress(6, "New", updatedMs = NOW_MS) // no previous entry
        api.watchingFailIds = setOf(2L, 3L, 4L, 5L, 6L)
        val after = repo().home()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), after.continueWatching.map { it.itemId }) // R1 order kept, 6 left out
        assertEquals(before.continueWatching.drop(1), after.continueWatching.drop(1))
    }

    @Test fun R6_freshRowsThatComeBackEmpty_keepThePreviousOnes() = runTest {
        fullHome()
        val before = repo().home()
        api.fresh = emptyList(); api.hot = emptyList()
        val after = repo().home()
        assertEquals(before.freshMovies, after.freshMovies)
        assertEquals(before.hot, after.hot)
    }

    @Test fun R6_keepOrReplace_isKeyedOnFailureNotEmptiness() {
        val old = listOf(1, 2)
        assertEquals(old, homePart(old, Result.failure(java.io.IOException())))
        assertEquals(emptyList<Int>(), homePart(old, Result.success(emptyList())))
        assertEquals(old, homePart(old, Result.success(emptyList()), emptyMeansFailed = true))
        assertEquals(listOf(3), homePart(old, Result.success(listOf(3))))
    }
}
