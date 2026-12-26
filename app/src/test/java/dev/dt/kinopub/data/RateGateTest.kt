package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.RateGate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** kino.pub's 429: the cooldown really stops traffic, and background work does not hold a search (2026-12-26). */
@OptIn(ExperimentalCoroutinesApi::class)
class RateGateTest {
    private val sent = mutableListOf<Pair<Long, Boolean>>() // time, background?

    private fun TestScope.gate() = RateGate({ currentTime }, { delay(it) })
    private suspend fun TestScope.call(g: RateGate, bg: Boolean, code: () -> Int) =
        g.send(bg, "x") { sent += currentTime to bg; delay(60); code() to "{}" }

    @Test fun queuedCallsWaitOutTheCooldown() = runTest {
        val g = gate()
        // 50 Continue checks at once while kino.pub refuses everything for 5 s.
        val codes = (1..50).map { async { call(g, bg = true) { if (currentTime < 5_000) 429 else 200 }.first } }.awaitAll()
        assertTrue("a check gave up", codes.all { it == 200 })
        // Once the first 429 arrived (60 ms) only calls already on the wire may finish: 2 lanes.
        assertEquals(0, sent.count { it.first in 61..2_999 })
    }

    @Test fun backgroundStorm_holdsATapAtMostOneShortPause_andTheTapGoesFirst() = runTest {
        val g = gate()
        // The limit stays on for background traffic; the search would be accepted.
        val storm = launch { repeat(300) { launch { call(g, bg = true) { 429 } } } }
        delay(20_000)
        val t0 = currentTime
        assertEquals(200, call(g, bg = false) { 200 }.first)
        assertTrue("search took ${currentTime - t0} ms", currentTime - t0 <= 3_100)
        storm.cancel()
    }

    @Test fun backgroundProbesSlowDownWhileTheLimitHolds() = runTest {
        val g = gate()
        val storm = launch { repeat(300) { launch { call(g, bg = true) { 429 } } } }
        delay(60_000)
        assertTrue("${sent.size} calls in a minute of 429s", sent.size <= 12)
        storm.cancel()
    }
}
