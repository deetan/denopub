package dev.dt.kinopub.ui.search

import dev.dt.kinopub.data.api.AssistantAnswer
import dev.dt.kinopub.data.api.AssistantQuestion
import dev.dt.kinopub.data.api.AssistantTitle
import dev.dt.kinopub.data.api.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** One box: typed text searches the catalogue, a dictated phrase or 🔍 goes to Claude (owner, 2026-12-26). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val main = StandardTestDispatcher()
    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() = Dispatchers.resetMain()

    private val searched = mutableListOf<String>()
    private val asked = mutableListOf<AssistantQuestion>()
    private val catalogue = mapOf("Питт" to listOf(Item(1, "Питт / The Pitt", type = "serial", year = 2025)))
    private var answer: suspend (AssistantQuestion) -> AssistantAnswer = { AssistantAnswer("c1", "chat", "Да.") }

    private fun vm() = SearchViewModel(
        search = { q, _ -> searched += q; catalogue[q].orEmpty() },
        ask = { q -> asked += q; answer(q) },
        find = { t -> if (t.tconst == "tt0") null else Item(t.tconst.removePrefix("tt").toLong(), "${t.title} / ${t.title}", year = t.year) },
        watching = { listOf("Foundation") },
        log = {},
    )
    private fun SearchViewModel.type(s: String) = s.indices.forEach { onText(s.substring(0, it + 1)) }
    private fun title(n: Int) = AssistantTitle("tt$n", "T$n", year = 2020, imdb = 7.5, reason = "r$n")

    @Test fun typing_searchesTheCatalogue_neverClaude() = runTest(main) {
        val vm = vm()
        vm.type("Питт"); advanceUntilIdle()
        assertEquals(listOf("Питт"), searched)
        assertEquals(1L, vm.state.value.results.single().item.id)
        assertTrue(asked.isEmpty())
    }

    @Test fun dictatedPhrase_goesToClaude_onceItRests_andShowsWhatKinopubHas() = runTest(main) {
        answer = { AssistantAnswer("c1", "recommend", "Вот что подойдёт.", titles = listOf(title(5), title(0), title(6))) }
        val vm = vm()
        vm.onText("Что"); vm.onText("Что посмотреть"); vm.onText("Что посмотреть на Новый год"); advanceUntilIdle()
        assertEquals("Что посмотреть на Новый год", asked.single().text)
        assertEquals(listOf("Foundation"), asked.single().watching)
        assertTrue(searched.isEmpty())
        val s = vm.state.value
        assertEquals(listOf(5L, 6L), s.results.map { it.item.id })
        assertEquals(7.5, s.results[0].imdb!!, 0.0)
        assertEquals("", s.query); assertFalse(s.thinking); assertEquals(1, s.answers)
    }

    @Test fun nextPhrase_continuesTheConversation_withTheScreen_andOpens() = runTest(main) {
        answer = { q ->
            if (q.conversation == null) AssistantAnswer("c1", "recommend", "Вот.", titles = listOf(title(5), title(6)))
            else AssistantAnswer("c1", "open", "Открываю.", open = 2)
        }
        val vm = vm()
        vm.onText("Новый год"); advanceUntilIdle()
        vm.onText("открой второй"); advanceUntilIdle()
        assertEquals("c1", asked[1].conversation)
        assertEquals(listOf("T5 (2020)", "T6 (2020)"), asked[1].screen)
        assertEquals(6L, vm.state.value.open)
        assertEquals(2, vm.state.value.results.size)
    }

    @Test fun spokenTitle_searchesTheCatalogueByTheNameClaudeHeard() = runTest(main) {
        answer = { AssistantAnswer("c1", "title", "", query = "Питт", titles = listOf(title(9))) }
        val vm = vm()
        vm.onText("сериал Пит"); advanceUntilIdle()
        assertEquals(1L, vm.state.value.results.single().item.id)
    }

    @Test fun searchKey_sendsTypedTextToClaude() = runTest(main) {
        val vm = vm()
        vm.type("Новый год"); vm.submit(); advanceUntilIdle()
        assertEquals("Новый год", asked.single().text)
        assertTrue(searched.isEmpty())
    }

    @Test fun claudeFails_catalogueStillAnswers() = runTest(main) {
        answer = { throw java.io.IOException("нет сети") }
        val vm = vm()
        vm.onText("Питт"); advanceUntilIdle()
        assertEquals(1L, vm.state.value.results.single().item.id)
        assertEquals("Claude не ответил: нет сети", vm.state.value.status)
        assertFalse(vm.state.value.thinking)
    }

    @Test fun typingWhileClaudeThinks_dropsTheQuestion() = runTest(main) {
        answer = { awaitCancellation() }
        val vm = vm()
        vm.type("Новый год"); vm.submit(); testScheduler.runCurrent()
        assertTrue(vm.state.value.thinking)
        vm.type("Питт"); advanceUntilIdle()
        assertFalse(vm.state.value.thinking)
        assertNull(vm.state.value.asked)
        assertEquals(1L, vm.state.value.results.single().item.id)
    }

    @Test fun dictationIsWholeWords() {
        assertTrue(isDictated("", "Питт"))
        assertTrue(isDictated("Что ", "Что посмотреть вечером"))
        assertFalse(isDictated("", "П"))
        assertFalse(isDictated("Пи", "Питт "))     // a suggestion finishing the word
        assertFalse(isDictated("Питт", "Пит"))
    }
}
