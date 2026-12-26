package dev.dt.kinopub.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.dt.kinopub.data.api.AssistantAnswer
import dev.dt.kinopub.data.api.AssistantQuestion
import dev.dt.kinopub.data.api.AssistantTitle
import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.ui.common.splitTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A poster in the grid; [reason] is Claude's, only on its picks. */
data class Found(val item: Item, val imdb: Double? = item.imdbRating, val reason: String? = null)

data class SearchState(
    val query: String = "",
    val type: String? = null,
    val results: List<Found> = emptyList(),
    val status: String? = null,
    /** The last question sent to Claude, as heard, and its answer. */
    val asked: String? = null,
    val reply: String? = null,
    val thinking: Boolean = false,
    /** Bumped when Claude's posters land: the screen moves focus to the first one. */
    val answers: Int = 0,
    /** «открой первый»: open this title once, then [SearchViewModel.opened]. */
    val open: Long? = null,
)

/** Whole words landing at once: the TV keyboard's voice input, not a key press. */
internal fun isDictated(old: String, new: String): Boolean {
    if (!new.startsWith(old.trimEnd())) return false
    val added = new.substring(old.trimEnd().length).trim()
    return if (old.isBlank()) added.length >= 3 else ' ' in added
}

/**
 * One box for everything (owner, 2026-12-26): typed text searches kino.pub as he types; a dictated
 * phrase, or 🔍 on the keyboard, goes to Claude, which tells a title from a wish. The next phrase
 * continues the same conversation; leaving Search ends it.
 */
class SearchViewModel(
    private val search: suspend (String, String?) -> List<Item>,
    private val ask: suspend (AssistantQuestion) -> AssistantAnswer,
    private val find: suspend (AssistantTitle) -> Item?,
    private val watching: () -> List<String> = { emptyList() },
    private val log: (String) -> Unit = { android.util.Log.i("denopub", it) },
) : ViewModel() {
    private val _state = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = _state

    /** Poster last opened, to put focus back on return from its card. */
    var lastOpened: Long? = null

    private var conversation: String? = null
    private var catalogue: Job? = null
    private var question: Job? = null
    private var dictated = false

    fun onText(new: String) {
        val old = _state.value.query
        if (new == old) return
        _state.update { it.copy(query = new) }
        // Voice input can land in several pieces; it is over when the text rests.
        dictated = new.isNotBlank() && (dictated || isDictated(old, new))
        log("assistant: input ${old.length} -> ${new.length} chars, dictated=$dictated")
        catalogue?.cancel()
        if (dictated) {
            catalogue = viewModelScope.launch { delay(DICTATION_REST_MS); submit() }
        } else {
            // Typing a title means he is no longer waiting for the answer.
            if (new.isNotBlank() && question?.isActive == true) { question?.cancel(); _state.update { it.copy(thinking = false, asked = null) } }
            catalogue = viewModelScope.launch { delay(TYPING_REST_MS); searchCatalogue(new.trim()) }
        }
    }

    fun setType(type: String?) {
        _state.update { it.copy(type = type) }
        val q = _state.value.query.trim()
        if (q.length >= 2) { catalogue?.cancel(); catalogue = viewModelScope.launch { searchCatalogue(q) } }
    }

    fun opened() = _state.update { it.copy(open = null) }

    private suspend fun searchCatalogue(q: String) {
        if (q.length < 2) {
            // An emptied field keeps Claude's posters; without an answer there is nothing to show.
            if (_state.value.reply == null) _state.update { it.copy(results = emptyList(), status = null) }
            return
        }
        runSearch(
            { search(q, _state.value.type) },
            { r -> _state.update { it.copy(results = r.map(::Found), asked = null, reply = null) } },
            { s -> _state.update { it.copy(status = s) } },
        )
    }

    /** The phrase in the box goes to Claude. */
    fun submit() {
        val text = _state.value.query.trim()
        if (text.length < 2) return
        dictated = false
        question?.cancel()
        val screen = _state.value.results.take(20).map { it.item.label() }
        _state.update { it.copy(query = "", asked = text, reply = null, thinking = true, status = null) }
        question = viewModelScope.launch {
            val at = System.currentTimeMillis()
            try {
                val a = ask(AssistantQuestion(text, conversation, screen, if (conversation == null) watching() else emptyList()))
                conversation = a.conversation
                log("assistant: ${a.intent}, ${a.titles.size} titles in ${System.currentTimeMillis() - at} ms")
                show(a)
                log("assistant: shown ${_state.value.results.size} posters after ${System.currentTimeMillis() - at} ms")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("assistant: failed: ${e.message?.take(200)}")
                // Without Claude the box is still a search.
                val r = runCatching { search(text, _state.value.type) }.getOrDefault(emptyList())
                _state.update {
                    it.copy(thinking = false, results = r.map(::Found), status = "Claude не ответил: ${e.message ?: "нет сети"}", answers = it.answers + if (r.isEmpty()) 0 else 1)
                }
            }
        }
        // Not [catalogue]?.cancel() before the launch: submit() runs inside that job after dictation.
        catalogue?.cancel()
    }

    private suspend fun show(a: AssistantAnswer) {
        val current = _state.value.results
        val target = a.open?.let { current.getOrNull(it - 1) }
        if (a.intent == "open" && target != null) {
            _state.update { it.copy(thinking = false, reply = a.reply, open = target.item.id) }
            return
        }
        var found = emptyList<Found>()
        if (a.intent == "title" && !a.query.isNullOrBlank()) {
            found = runCatching { search(a.query, _state.value.type) }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList()).map(::Found)
        }
        if (found.isEmpty() && a.titles.isNotEmpty()) found = onKinopub(a.titles)
        _state.update {
            when {
                found.isNotEmpty() -> it.copy(thinking = false, reply = a.reply, results = found, answers = it.answers + 1)
                // A question about what is on screen: the posters stay.
                a.intent == "chat" || a.intent == "open" -> it.copy(thinking = false, reply = a.reply)
                else -> it.copy(thinking = false, reply = a.reply, results = emptyList(), status = "На kino.pub этого не нашлось")
            }
        }
    }

    /** Claude's titles that kino.pub has, in its order. */
    private suspend fun onKinopub(titles: List<AssistantTitle>): List<Found> = coroutineScope {
        titles.map { t ->
            async { withTimeoutOrNull(FIND_TIMEOUT_MS) { runCatching { find(t) }.getOrNull() }?.let { Found(it, t.imdb, t.reason) } }
        }.awaitAll().filterNotNull().distinctBy { it.item.id }.take(MAX_POSTERS)
    }

    companion object {
        const val TYPING_REST_MS = 400L
        const val DICTATION_REST_MS = 1_200L
        const val FIND_TIMEOUT_MS = 12_000L
        const val MAX_POSTERS = 12
    }
}

private fun Item.label() = splitTitle(title).let { (ru, orig) -> "${orig ?: ru}${year?.let { " ($it)" }.orEmpty()}" }
