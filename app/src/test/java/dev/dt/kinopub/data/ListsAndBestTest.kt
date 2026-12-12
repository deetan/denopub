package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.BookmarkFolder
import dev.dt.kinopub.data.api.Item
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Ported from Natapub PR #4: other bookmark folders as Home rows, the list picker, «Лучшее за 2 года». */
class ListsAndBestTest {
    @get:Rule val tmp = TemporaryFolder()
    private val api = FakeKinopub()
    private val prefs = FakePrefs()
    private fun repo() = Repository(api, prefs, tmp.root) { NOW_MS } // NOW_MS is in 2025

    private val AV = 80L
    private val SPARE = 81L
    private val EMPTY = 82L

    private fun put(folder: Long, vararg ids: Long) = ids.forEach { id ->
        api.items.putIfAbsent(id, movieItem(id, "Item $id"))
        api.bookmarks.getOrPut(folder) { mutableListOf() } += id
    }

    private fun folders() {
        api.folders = listOf(
            BookmarkFolder(AV, "AV "), BookmarkFolder(WISHLIST_FOLDER, "Wishlist"),
            BookmarkFolder(SPARE, "Хочу посмотреть"), BookmarkFolder(EMPTY, "Пусто"),
        )
        put(WISHLIST_FOLDER, 1)
        put(AV, 10, 11, 10)
        put(SPARE, 20)
    }

    // ---------- 1.1 other folders ----------

    @Test fun otherFolders_becomeRows_spareAndEmptyHidden() = runTest {
        folders()
        val home = repo().home()
        assertEquals(listOf(1L), home.wishlist.map { it.item.id })
        assertEquals(1, home.lists.size)
        val av = home.lists.single()
        assertEquals(AV, av.id)
        assertEquals("AV", av.title)
        assertEquals(listOf(10L, 11L), av.items.map { it.id }) // duplicate shown once
        assertEquals(home, repo().cachedHome()) // in home.json
    }

    @Test fun otherFolders_failedLoadKeepsRows_R6() = runTest {
        folders()
        val before = repo().home()
        api.offline = true
        assertEquals(before.lists, repo().home().lists)
    }

    @Test fun otherFolders_lastItemRemoved_rowGoes_R4() = runTest {
        folders()
        val repo = repo()
        assertEquals(1, repo.home().lists.size)
        assertFalse(repo.removeFromFolder(10, AV))
        assertFalse(repo.removeFromFolder(11, AV))
        assertEquals(2 + 1, api.removeCalls.get()) // 10 was stored twice
        assertEquals(emptyList<BookmarkList>(), repo.home().lists)
    }

    @Test fun oldCacheWithoutNewFields_stillLoads_R6() {
        java.io.File(tmp.root, "home.json").writeText(
            """{"continueWatching":[],"wishlist":[],"freshMovies":[{"id":5,"title":"X"}],"freshSerials":[],"hot":[]}""",
        )
        val c = repo().cachedHome()!!
        assertEquals(listOf(5L), c.freshMovies.map { it.id })
        assertTrue(c.lists.isEmpty() && c.goodRecent.isEmpty())
    }

    // ---------- 1.2 list picker ----------

    @Test fun listsFor_wishlistFirst_spareOnlyWhileIn() = runTest {
        folders()
        val r = repo()
        assertEquals(listOf(WISHLIST_FOLDER to true, AV to false, EMPTY to false), r.listsFor(1).map { it.id to it.inIt })
        assertEquals(listOf(WISHLIST_FOLDER to false, AV to false, SPARE to true, EMPTY to false), r.listsFor(20).map { it.id to it.inIt })
    }

    @Test fun setInList_togglesAnyFolder() = runTest {
        folders()
        val r = repo()
        r.setInList(1, AV, on = true)
        r.setInList(1, AV, on = true) // no second copy
        assertEquals(listOf(10L, 11L, 10L, 1L), api.bookmarks.getValue(AV).toList())
        r.setInList(10, AV, on = false) // both copies
        assertEquals(listOf(11L, 1L), api.bookmarks.getValue(AV).toList())
        r.setInList(1, WISHLIST_FOLDER, on = false)
        assertTrue(api.bookmarks.getValue(WISHLIST_FOLDER).isEmpty())
    }

    // ---------- 1.3 «Лучшее за 2 года» ----------

    private fun film(id: Long, year: Int, rating: Double?, votes: Int?, type: String = "movie") =
        Item(id = id, title = "F$id", type = type, year = year, imdbRating = rating, imdbVotes = votes)

    @Test fun goodRecentFilter_rules() {
        val xs = listOf(
            film(1, 2025, 7.5, 5000), film(2, 2024, 8.1, 1200), film(3, 2023, 9.0, 99999), // too old
            film(4, 2025, 6.9, 50000), film(5, 2025, 9.1, 40), film(6, 2025, 7.5, 0), film(7, 2025, 7.5, null),
            film(8, 2025, 8.5, 9000, type = "serial"), film(9, 2025, 7.5, 9000), film(1, 2025, 7.5, 5000),
        )
        assertEquals(listOf(2L, 9L, 1L, 6L, 7L), goodRecentFilter(xs, 2024).map { it.id })
        // No cap (owner, 2026-12-12): every qualifying film is in the pool.
        assertEquals(260, goodRecentFilter((1L..260L).map { film(it, 2025, 8.0, 2000) }, 2024).size)
    }

    @Test fun goodRecent_readsEveryPage_noCap() = runTest {
        api.catalog = (1L..520L).map { film(it, 2025, if (it % 2 == 0L) 7.2 else 6.0, 2000) }
        val got = repo().goodRecent()
        assertEquals(260, got.size)
        assertEquals("type=movie year=2024-2025 cond=imdb_rating>=7 sort=views- page=1 perpage=50", api.itemsQueries.first())
        assertEquals(11, api.itemsQueries.size) // all 11 pages, not "until 40"
    }

    @Test fun goodRecent_safetyStopAt40Pages() = runTest {
        api.catalog = (1L..2500L).map { film(it, 2025, 7.5, 2000) }
        repo().goodRecent()
        assertEquals(GOOD_PAGES, api.itemsQueries.size)
    }

    @Test fun goodRecent_conditionsRefused_retriesWithout() = runTest {
        api.conditionsRefused = true
        api.catalog = listOf(film(1, 2025, 7.0, 1000), film(2, 2025, 5.0, 1000))
        assertEquals(listOf(1L), repo().goodRecent().map { it.id })
        assertEquals(listOf("cond=imdb_rating>=7", "cond=null"), api.itemsQueries.map { it.split(' ')[2] })
    }
}
