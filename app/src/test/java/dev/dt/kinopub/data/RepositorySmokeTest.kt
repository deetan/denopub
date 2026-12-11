package dev.dt.kinopub.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RepositorySmokeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun unfinishedMovieGetsACard() = runTest {
        val api = FakeKinopub().apply { addMovieInProgress(1, "Dune") }
        val repo = Repository(api, FakePrefs(), tmp.root) { NOW_MS }
        val list = repo.continueWatching()
        assertEquals(listOf("Dune"), list.map { it.title })
        assertEquals(600, list.single().target.startSec)
    }
}
