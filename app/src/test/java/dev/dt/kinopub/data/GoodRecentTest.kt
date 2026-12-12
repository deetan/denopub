package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.DownBreaker
import dev.dt.kinopub.data.api.Item
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** «Лучшее за 2 года» pool (background load, batches, ↻ wrap, years, hidden, watched) and the outage breaker. */
class GoodRecentTest {
    @get:Rule val tmp = TemporaryFolder()
    private val api = FakeKinopub()
    private val prefs = FakePrefs()
    private var clock = NOW_MS
    private fun repo() = Repository(api, prefs, tmp.root) { clock }

    private fun film(id: Long, rating: Double = 7.5, votes: Int = 5000, year: Int = 2025) =
        Item(id = id, title = "F$id", type = "movie", year = year, imdbRating = rating, imdbVotes = votes)

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) =
        java.util.Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, min) }.timeInMillis

    // ---------- pool ----------

    @Test fun pool_sortedBestFirst_votesRuleKept() = runTest {
        api.catalog = listOf(film(1, 7.1), film(2, 8.4), film(3, 9.5, votes = 50), film(4, 7.8, votes = 0), film(5, 6.5))
        assertEquals(listOf(2L, 4L, 1L), repo().goodRecent().map { it.id })
    }

    @Test fun home_doesNotWaitForThePool_refreshPatchesTheCache() = runTest {
        api.catalog = (1L..70L).map { film(it) }
        val r = repo()
        assertTrue(r.home().goodRecent.isEmpty())
        assertEquals(0, api.itemsQueries.size) // home() itself never reads `items`
        assertEquals(70, r.refreshGoodPool().size)
        assertEquals(70, r.cachedHome()!!.goodRecent.size) // in home.json
        assertEquals(70, r.home().goodRecent.size) // and in the next Home
    }

    @Test fun pool_failedLoadKeepsThePrevious_R6() = runTest {
        api.catalog = (1L..30L).map { film(it) }
        repo().home(); repo().refreshGoodPool()
        api.offline = true
        val fresh = repo() // new launch: no in-memory pool
        assertEquals(30, fresh.refreshGoodPool().size)
        assertEquals(30, fresh.home().goodRecent.size)
    }

    @Test fun pool_reloadsAtMostEvery6h() = runTest {
        api.catalog = (1L..10L).map { film(it) }
        val r = repo()
        r.refreshGoodPool(); val n = api.itemsQueries.size
        r.refreshGoodPool()
        assertEquals(n, api.itemsQueries.size)
        clock += GOOD_TTL_MS + 1
        r.refreshGoodPool()
        assertTrue(api.itemsQueries.size > n)
    }

    // ---------- batches ----------

    @Test fun batches_ofTheRecRowCount_wrapAround() {
        val pool = (1L..45L).map { film(it) }
        assertEquals(RecsState.PER_ROW, 20)
        assertEquals((1L..20L).toList(), goodBatch(pool, 0).map { it.id })
        assertEquals((21L..40L).toList(), goodBatch(pool, 1).map { it.id })
        assertEquals((41L..45L).toList(), goodBatch(pool, 2).map { it.id }) // short last batch
        assertEquals((1L..20L).toList(), goodBatch(pool, 3).map { it.id }) // ↻ after the last: start again
        assertEquals(pool.take(7), goodBatch(pool.take(7), 5))
        assertTrue(goodBatch(emptyList(), 2).isEmpty())
    }

    // ---------- years ----------

    @Test fun years_janToApril_lastTwoFullYearsPlusThis_fromMay_lastAndThis() {
        assertEquals(2025..2027, goodYears(at(2027, 1, 2, 12, 0)))
        assertEquals(2025..2027, goodYears(at(2027, 4, 30, 23, 59)))
        assertEquals(2026..2027, goodYears(at(2027, 5, 1, 0, 1)))
        assertEquals(2026..2027, goodYears(at(2027, 12, 31, 12, 0)))
    }

    @Test fun years_windowGoesIntoTheQuery() = runTest {
        clock = at(2027, 4, 30, 12, 0)
        api.catalog = listOf(film(1, year = 2025), film(2, year = 2024))
        assertEquals(listOf(1L), repo().goodRecent().map { it.id })
        assertTrue(api.itemsQueries.first().contains("year=2025-2027"))
        clock = at(2027, 5, 1, 12, 0); api.itemsQueries.clear()
        assertTrue(repo().goodRecent().isEmpty()) // 2025 is out from May
        assertTrue(api.itemsQueries.first().contains("year=2026-2027"))
    }

    // ---------- hidden / watched ----------

    @Test fun hidden_isPersisted_andLeftOutOfThePool() = runTest {
        api.catalog = (1L..5L).map { film(it) }
        repo().setGoodHidden(3, true)
        assertEquals(setOf(3L), repo().goodHidden()) // a fresh repo reads it back (prefs)
        assertEquals(listOf(1L, 2L, 4L, 5L), repo().goodRecent().map { it.id }.sorted())
        repo().setGoodHidden(3, false)
        assertEquals(5, repo().goodRecent().size)
    }

    @Test fun watchedOrStarted_areLeftOut_andChecksAreCached() = runTest {
        api.catalog = (1L..6L).map { film(it) }
        api.historyPages = mapOf(1 to listOf(history(film(1), NOW_MS)))           // in history
        api.addMovieInProgress(2)                                                   // unfinished on kino.pub
        prefs.started[3] = NOW_MS                                                   // «Начал смотреть» here
        api.watchingInfo[4] = moviePart(status = 1)                                 // watched elsewhere
        api.watchingInfo[5] = moviePart(status = -1, time = 300)                    // started elsewhere
        assertEquals(listOf(6L), repo().goodRecent().map { it.id })
        val calls = api.watchingCalls.get()
        assertEquals(listOf(6L), repo().goodRecent().map { it.id })
        assertEquals(calls, api.watchingCalls.get()) // no /watching again within the re-check window
    }

    // ---------- outage breaker ----------

    @Test fun breaker_pausesAfter3Downs_probeThenLongerPause_successResets() {
        var t = 0L
        val logs = mutableListOf<String>()
        val b = DownBreaker({ t }, { logs += it })
        fun paused() = try { b.check(); false } catch (e: java.io.IOException) { assertTrue(e.message!!.startsWith("kino.watch не отвечает")); true }
        b.onDown("HTTP 502"); b.onDown("HTTP 502")
        assertTrue(!paused())
        b.onDown("HTTP 502")
        assertTrue(paused())
        assertEquals("kinopub: down (3× HTTP 502), pausing 60s", logs.last())
        t += 59_000; assertTrue(paused())
        t += 1_001; assertTrue(!paused()) // probe allowed
        b.onDown("timeout")                // probe failed: pause again, longer
        assertTrue(paused())
        assertEquals("kinopub: down (4× timeout), pausing 120s", logs.last())
        t += 120_001; assertTrue(!paused())
        b.onSuccess()
        assertEquals("kinopub: back", logs.last())
        b.onDown("HTTP 500"); b.onDown("HTTP 500")
        assertTrue(!paused()) // counter was reset
        repeat(10) { t += 400_000; b.onDown("HTTP 503") }
        assertTrue(logs.last().endsWith("pausing 300s")) // capped at 5 min
        assertTrue(DownBreaker.isDown(502, "") && DownBreaker.isDown(200, " <html>") && !DownBreaker.isDown(429, "{}") && !DownBreaker.isDown(404, "{}"))
        if (logs.isEmpty()) fail()
    }
}
