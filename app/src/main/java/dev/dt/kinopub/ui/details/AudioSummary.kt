package dev.dt.kinopub.ui.details

import dev.dt.kinopub.data.ResumeTarget
import dev.dt.kinopub.data.api.AudioTrack
import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.Video
import dev.dt.kinopub.ui.player.PlayerController

/** The film part / episode «Смотреть» would start: its voiceovers are the ones worth showing. */
internal fun videoToPlay(item: Item, resume: ResumeTarget?): Video? =
    if (item.seasons.isNotEmpty()) {
        val s = item.seasons.firstOrNull { it.number == resume?.season } ?: item.seasons.first()
        s.episodes.firstOrNull { it.number == resume?.episode } ?: s.episodes.firstOrNull()
    } else item.videos.firstOrNull { it.number == resume?.episode } ?: item.videos.firstOrNull()

/**
 * Voiceovers in kino.pub's order, named like the player's chips (studio, else type, else language):
 * "LostFilm (многоголосый, 5.1)", "Оригинал (ENG)". Russian and stereo are the norm and not
 * spelled out. The same voiceover in several codecs is one entry, with its widest channel layout.
 */
internal fun audioLabels(audios: List<AudioTrack>): List<String> =
    audios.sortedBy { it.index }
        .groupBy { Triple(it.author.clean(), it.type.clean(), it.lang?.trim()?.uppercase().orEmpty()) }
        .map { (key, same) ->
            val (author, type, lang) = key
            // The original track may come with an empty language and no type (docs/kinopub-api.md).
            val name = author ?: type ?: lang.ifEmpty { "Оригинал" }
            val details = listOfNotNull(
                type?.lowercase()?.takeIf { author != null },
                lang.takeIf { it.isNotEmpty() && it != "RUS" && it != name },
                same.maxOf { it.channels ?: 0 }.takeIf { it > 2 }?.let { PlayerController.channelsLabel(it) },
            )
            if (details.isEmpty()) name else "$name (${details.joinToString(", ")})"
        }

private fun dev.dt.kinopub.data.api.Named?.clean(): String? = this?.title?.trim()?.takeIf { it.isNotEmpty() }
