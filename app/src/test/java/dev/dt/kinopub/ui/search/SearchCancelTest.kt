package dev.dt.kinopub.ui.search

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every key restarts the search; the search it replaces must not show its cancellation (2026-12-26). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SearchCancelTest {
    @Test fun replacedSearch_showsNoError() = runTest {
        val status = mutableListOf<String?>()
        val job = launch { runSearch({ awaitCancellation() }, {}, { status += it }) }
        runCurrent()
        job.cancel(); runCurrent()
        assertEquals(listOf<String?>("Ищу…"), status)
    }

    @Test fun failedSearch_showsTheError() = runTest {
        val status = mutableListOf<String?>()
        runSearch({ throw java.io.IOException("нет сети") }, {}, { status += it })
        assertEquals(listOf<String?>("Ищу…", "Ошибка: нет сети"), status)
    }
}
