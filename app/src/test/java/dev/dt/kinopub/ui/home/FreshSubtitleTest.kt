package dev.dt.kinopub.ui.home

import dev.dt.kinopub.data.RecItem
import dev.dt.kinopub.data.api.Item
import org.junit.Assert.assertEquals
import org.junit.Test

class FreshSubtitleTest {
    private fun rec(rating: Double?, reason: String?) =
        RecItem(Item(id = 1, title = "Т / T", type = "movie", year = 2025, imdbRating = rating), reason)
    private val r73 = "IMDb %.1f".format(7.3)

    @Test fun ratingGoesBetweenYearAndReason() =
        assertEquals("2025 · $r73 · как «Сёгун»", freshSubtitle(rec(7.3, "2025 · как «Сёгун»")))

    @Test fun ratingWithoutReason() = assertEquals("2025 · $r73", freshSubtitle(rec(7.3, "2025")))

    @Test fun noRatingKeepsReason() = assertEquals("2025 · как X", freshSubtitle(rec(null, "2025 · как X")))
}
