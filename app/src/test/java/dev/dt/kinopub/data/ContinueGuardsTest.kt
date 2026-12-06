package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.WatchingSerial
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Regression guards R1, R2, R3, R5 (see CLAUDE.md → "Regression guards"). */
class ContinueGuardsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val api = FakeKinopub()
    private val prefs = FakePrefs()
    private val repo get() = Repository(api, prefs, tmp.root) { NOW_MS }

    // ---------- R2: no candidate is cut by a cap ----------

    @Test fun R2_moreThan80Candidates_everyOneIsCheckedAndShown() = runTest {
        // 60 history titles + 30 subscribed serials + 10 unfinished movies = 100 candidates.
        val hist = (1L..60L).map { id -> movieItem(id).also { api.items[id] = it; api.watchingInfo[id] = moviePart(0, 300) } }
        api.historyPages = mapOf(1 to hist.take(50).mapIndexed { i, it -> history(it, NOW_MS - (i + 1) * 60_000L) },
            2 to hist.drop(50).mapIndexed { i, it -> history(it, NOW_MS - (51 + i) * 60_000L) })
        (101L..130L).forEach { api.addSubscribedSerial(it) }
        (201L..210L).forEach { api.addMovieInProgress(it) }

        val list = repo.continueWatching()

        assertEquals(100, api.watchingCalls.get())
        assertEquals(100, list.size)
        // The last subscribed serials (no history, Peppa's case) are there too.
        assertTrue(list.any { it.itemId == 130L })
        assertTrue(list.any { it.itemId == 210L })
    }

    @Test fun R2_playedTitleOutsideAllLists_isACandidateEvenWith100Others() = runTest {
        (101L..200L).forEach { api.addSubscribedSerial(it) }
        // Peppa: played here, absent from history and from /watching lists.
        api.items[999] = serialItem(999, "Peppa Pig")
        api.watchingInfo[999] = serialSeason(1 to 300, -1 to 0)
        prefs.played[999] = NOW_MS - 60_000

        val list = repo.continueWatching()

        assertEquals(101, api.watchingCalls.get())
        assertEquals("Peppa Pig", list.first().title)
    }
}
