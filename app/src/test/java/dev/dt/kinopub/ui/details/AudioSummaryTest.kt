package dev.dt.kinopub.ui.details

import dev.dt.kinopub.data.ResumeTarget
import dev.dt.kinopub.data.api.AudioTrack
import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.Named
import dev.dt.kinopub.data.api.Season
import dev.dt.kinopub.data.api.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioSummaryTest {
    private fun a(i: Int, author: String?, type: String?, lang: String? = "rus", ch: Int? = 2, codec: String = "aac") =
        AudioTrack(index = i, codec = codec, channels = ch, lang = lang, type = type?.let { Named(title = it) }, author = author?.let { Named(title = it) })

    @Test fun manifestOrderStudioTypeAndChannels() = assertEquals(
        listOf("Невафильм (дубляж, 5.1)", "LostFilm (многоголосый)", "Оригинал (ENG)"),
        audioLabels(listOf(a(3, null, "Оригинал", "eng"), a(1, "Невафильм", "Дубляж", ch = 6), a(2, "LostFilm", "Многоголосый"))),
    )

    @Test fun sameVoiceoverInTwoCodecsIsOneEntry() = assertEquals(
        listOf("Невафильм (дубляж, 5.1)"),
        audioLabels(listOf(a(1, "Невафильм", "Дубляж"), a(2, "Невафильм", "Дубляж", ch = 6, codec = "ac3"))),
    )

    @Test fun missingMetadata() {
        assertEquals(listOf("Оригинал"), audioLabels(listOf(a(1, null, null, lang = ""))))
        assertEquals(listOf("UKR"), audioLabels(listOf(a(1, "", " ", lang = "ukr", ch = null))))
        assertEquals(emptyList<String>(), audioLabels(emptyList()))
    }

    @Test fun serialUsesTheEpisodeToResume() {
        val it = Item(
            id = 1, title = "Т", type = "serial",
            seasons = listOf(1, 2).map { s -> Season(number = s, episodes = listOf(1, 2).map { e -> Video(id = s * 10L + e, number = e) }) },
        )
        assertEquals(22L, videoToPlay(it, ResumeTarget(1, 2, 2, 0))?.id)
        assertEquals(11L, videoToPlay(it, null)?.id)
        assertNull(videoToPlay(Item(id = 2, title = "Ф", type = "movie"), null))
    }
}
