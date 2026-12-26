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

    // ---------- R1: Continue sorts by last activity; the title just played leads its row ----------

    @Test fun R1_titleWithOnlyALocalPlayedStamp_leadsItsRow() = runTest {
        // Peppa: kino.pub history never lists it; only this app's playedAt knows it was just watched.
        api.items[999] = serialItem(999, "Peppa Pig")
        api.watchingInfo[999] = serialSeason(1 to 300, -1 to 0)
        prefs.played[999] = NOW_MS - 60_000
        prefs.kids[999] = true
        val bluey = serialItem(998, "Bluey").also { api.items[998] = it }
        api.watchingInfo[998] = serialSeason(1 to 300, -1 to 0, updatedSec = (NOW_MS - DAY_MS) / 1000)
        api.historyPages = mapOf(1 to listOf(history(bluey, NOW_MS - 2 * 3600_000)))
        prefs.kids[998] = true

        val kids = HomeData(repo.continueWatching(), emptyList(), emptyList(), emptyList(), emptyList()).continueKids
        assertEquals(listOf("Peppa Pig", "Bluey"), kids.map { it.title })
    }

    @Test fun R1_sortKeyIsTheLatestOfHistoryStartedPlayedAndUpdated() = runTest {
        val h = movieItem(1, "by history").also { api.items[1] = it; api.watchingInfo[1] = moviePart(0, 100) }
        api.historyPages = mapOf(1 to listOf(history(h, NOW_MS - 4 * 3600_000)))
        api.items[2] = movieItem(2, "by started"); api.watchingInfo[2] = moviePart(-1, 0)
        prefs.started[2] = NOW_MS - 3 * 3600_000
        api.items[3] = movieItem(3, "by played"); api.watchingInfo[3] = moviePart(0, 100)
        prefs.played[3] = NOW_MS - 2 * 3600_000
        api.addMovieInProgress(4, "by updated", updatedMs = NOW_MS - 1 * 3600_000)
        api.addSubscribedSerial(5, "no timestamp")

        val list = repo.continueWatching()
        assertEquals(listOf("by updated", "by played", "by started", "by history", "no timestamp"), list.map { it.title })
        assertEquals(NOW_MS - 2 * 3600_000, list[1].lastActivityMs)
    }

    // ---------- R5: half-watched unsubscribed serials within 120 days stay ----------

    private fun unsubscribed(id: Long, title: String, touchedDaysAgo: Long, vararg eps: Pair<Int, Int>) {
        api.items[id] = serialItem(id, title)
        api.serials = api.serials + WatchingSerial(id, title, "serial", subscribed = false)
        api.watchingInfo[id] = serialSeason(*eps, updatedSec = (NOW_MS - touchedDaysAgo * DAY_MS) / 1000)
    }

    @Test fun R5_halfWatchedUnsubscribedSerial_inside120Days_isOnContinue() = runTest {
        // Foundation: stopped mid S1·E2 three months ago, gone from the two history pages.
        unsubscribed(700, "Foundation", touchedDaysAgo = 90, 1 to 3000, 0 to 1200, -1 to 0)
        val e = repo.continueWatching().single()
        assertEquals("Foundation", e.title)
        assertEquals(2, e.target.episode)
        assertEquals(1200, e.target.startSec)
    }

    @Test fun R5_halfWatchedUnsubscribedSerial_outside120Days_isNot() = runTest {
        unsubscribed(701, "Dropped long ago", touchedDaysAgo = 150, 1 to 3000, 0 to 1200, -1 to 0)
        assertEquals(emptyList<ContinueEntry>(), repo.continueWatching())
    }

    @Test fun R5_unsubscribedSerial_lastEpisodeWatchedToItsEnd_isOnContinue() = runTest {
        // Owner, 2026-12-26: a serial he follows was nowhere to be found; it is "in progress" between episodes too.
        unsubscribed(702, "Between episodes", touchedDaysAgo = 10, 1 to 3000, -1 to 0)
        assertEquals(2, repo.continueWatching().single().target.episode)
    }

    @Test fun R5_newSeasonOfASerialKinoWatchListsNowhere_isOnContinue() = runTest {
        // The Pitt: season 1 watched 20 months ago, season 2 out; only an old history page knows it.
        fun eps(st: Int, at: Long?) = (1..2).map { dev.dt.kinopub.data.api.WatchingVideo(id = it.toLong(), number = it, duration = 3000, status = st, updated = at) }
        val pitt = serialItem(705, "The Pitt").also { api.items[705] = it }
        val at = (NOW_MS - 600 * DAY_MS) / 1000
        api.watchingInfo[705] = dev.dt.kinopub.data.api.WatchingInfo(seasons = listOf(
            dev.dt.kinopub.data.api.WatchingSeason(number = 1, episodes = eps(1, at)), dev.dt.kinopub.data.api.WatchingSeason(number = 2, episodes = eps(-1, null))))
        api.historyPages = (1..3).associateWith { listOf(history(movieItem(it.toLong()), NOW_MS - it * DAY_MS)) } + (4 to listOf(history(pitt, at * 1000)))
        val r = repo
        assertEquals(emptyList<Long>(), r.continueWatching().map { it.itemId })
        assertTrue(r.refreshArchive())
        val e = r.continueWatching().single()
        assertEquals(705L to 2, e.itemId to e.target.season)
        assertEquals(4, r.archive.data().views.size)
        // kino.watch gone: the copy stays, on disk too.
        api.offline = true
        r.archive.refresh(force = true)
        assertEquals(4, repo.archive.data().views.size)
        assertEquals("The Pitt", repo.archive.data().titles.getValue(705).title)
    }

    @Test fun R5_unsubscribedSerial_allWatched_isNot() = runTest {
        unsubscribed(703, "Finished", touchedDaysAgo = 10, 1 to 3000, 1 to 3000)
        assertEquals(emptyList<ContinueEntry>(), repo.continueWatching())
    }

    @Test fun R5_unsubscribedSerial_removedFromContinue_staysOff() = runTest {
        unsubscribed(704, "Removed", touchedDaysAgo = 10, 1 to 3000, -1 to 0)
        api.items[704] = serialItem(704)
        repo.removeFromContinue(704) // kino.watch may keep the watched marks after a history clear
        assertEquals(emptyList<ContinueEntry>(), repo.continueWatching())
    }
}
