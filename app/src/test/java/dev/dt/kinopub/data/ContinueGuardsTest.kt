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

    // ---------- R3: «Начал смотреть» puts a title on Continue even with zero progress ----------

    /** A film started with «Начал смотреть» and never played: kino.pub ignored the 1-s marktime. */
    private fun spiderMan(startedDaysAgo: Long) {
        api.items[500] = movieItem(500, "Spider-Man")
        api.watchingInfo[500] = moviePart(status = -1, time = 0)
        prefs.started[500] = NOW_MS - startedDaysAgo * DAY_MS
    }

    @Test fun R3_startedMovieWithZeroProgress_isOnContinue() = runTest {
        spiderMan(startedDaysAgo = 0)
        api.addMovieInProgress(1, "Older film", updatedMs = NOW_MS - 3 * DAY_MS)
        val list = repo.continueWatching()
        assertEquals(listOf("Spider-Man", "Older film"), list.map { it.title })
        assertEquals(0, list.first().target.startSec)
    }

    @Test fun R3_startedMovieWithZeroProgress_staysAfter30Days() = runTest {
        spiderMan(startedDaysAgo = 45)
        val list = repo.continueWatching()
        assertEquals(listOf("Spider-Man"), list.map { it.title })
    }

    @Test fun R3_startedSerialWithZeroProgress_isOnContinue_alsoAfter30Days() = runTest {
        // Unsubscribed and never played: only the local stamp knows about it.
        api.items[600] = serialItem(600, "New serial")
        api.watchingInfo[600] = serialSeason(-1 to 0, -1 to 0)
        prefs.started[600] = NOW_MS - 45 * DAY_MS
        val e = repo.continueWatching().single()
        assertEquals(600L, e.itemId)
        assertEquals(1, e.target.season)
        assertEquals(1, e.target.episode)
    }

    @Test fun R3_resumeEntry_explicitGivesCardFromFirstPart() {
        val e = resumeEntry(movieItem(1), moviePart(-1, 0), newEpisodes = 0, explicit = true)
        assertEquals(1, e?.target?.episode)
        assertEquals(null, resumeEntry(movieItem(1), moviePart(-1, 0), newEpisodes = 0, explicit = false))
        // Finished titles never come back, explicit or not.
        assertEquals(null, resumeEntry(movieItem(1), moviePart(1, 6000), newEpisodes = 0, explicit = true))
    }
}
