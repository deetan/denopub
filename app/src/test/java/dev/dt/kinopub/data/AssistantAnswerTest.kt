package dev.dt.kinopub.data

import dev.dt.kinopub.data.api.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The movies service's answer as it really looks (recorded 2026-12-27), and its errors in words. */
class AssistantAnswerTest {
    @Test fun readsARealAnswer() {
        val a = Assistant.parse("""{"conversation": "c1", "intent": "title", "reply": "Ищу «Питт» — медицинскую драму о смене в приёмном отделении Питтсбурга.", "query": "Питт", "open": null, "titles": [{"tconst": "tt31938062", "title": "The Pitt", "original": null, "year": 2025, "kind": "series", "imdb": 8.9, "reason": "Одна смена в реанимации, час за часом", "myRating": null}], "debug": {"proposed": 1, "searches": 0, "claudeMs": 3406, "ms": 3532, "usd": 0.00473}}""")
        assertEquals("title", a.intent)
        assertEquals("Питт", a.query)
        assertNull(a.open)
        val t = a.titles.single()
        assertEquals("The Pitt", t.title)
        assertEquals("series", t.kind)
        assertEquals(2025, t.year)
    }

    @Test fun accountLimit_isSaidInWords() =
        assertEquals("лимит аккаунта Claude исчерпан, пробую другой, повторите через минуту", Assistant.message("ACCOUNT", 503))
}
