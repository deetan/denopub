package dev.dt.kinopub.data.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class ImdbVideo(val id: String, val name: String, val seconds: Int?, val thumbnail: String?, val url: String)
data class ImdbSimilar(val tconst: String, val title: String, val year: Int?, val series: Boolean)
/** A title linked to another on IMDb: original, remake, other version, spin-off, sequel. */
data class ImdbLink(val tconst: String, val title: String, val alt: String?, val year: Int?, val kind: String)
data class ImdbInfo(val plot: String?, val rating: Double?, val videos: List<ImdbVideo>)

/**
 * IMDb data via the GraphQL endpoint IMDb's own web app uses (no key). imdb.com pages are behind
 * an anti-bot wall (HTTP 202, empty body), this endpoint is not. Unofficial: may change.
 */
class ImdbClient(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = java.util.concurrent.ConcurrentHashMap<String, ImdbInfo>()

    suspend fun info(imdbNumericId: Long): ImdbInfo? = withContext(Dispatchers.IO) {
        val tt = "tt" + imdbNumericId.toString().padStart(7, '0')
        cache[tt]?.let { return@withContext it }
        runCatching {
            val q = """{ title(id: "$tt") { plot { plotText { plainText } } ratingsSummary { aggregateRating }
                primaryVideos(first: 10) { edges { node { id name { value } runtime { value } contentType { displayName { value } }
                thumbnail { url } playbackURLs { url videoMimeType videoDefinition } } } } } }"""
            val body = buildJsonObject { put("query", q) }.toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("https://caching.graphql.imdb.com/")
                .header("x-imdb-client-name", "imdb-web-next").post(body).build()
            http.newCall(req).execute().use { r ->
                val t = json.parseToJsonElement(r.body!!.string()).jsonObject["data"]!!.jsonObject["title"]!!.jsonObject
                val plot = t.path("plot", "plotText", "plainText")
                val rating = t.path("ratingsSummary", "aggregateRating")?.toDoubleOrNull()
                val videos = (t["primaryVideos"]?.jsonObject?.get("edges") as? JsonArray).orEmpty().mapNotNull { e ->
                    val n = e.jsonObject["node"]?.jsonObject ?: return@mapNotNull null
                    val type = n.path("contentType", "displayName", "value").orEmpty()
                    val name = n.path("name", "value").orEmpty()
                    // Trailers and teasers only; clips/featurettes are noise here.
                    if (!(type.contains("Trailer", true) || name.contains("Trailer", true) || name.contains("Teaser", true))) return@mapNotNull null
                    val urls = (n["playbackURLs"] as? JsonArray).orEmpty().map { it.jsonObject }
                    fun pick(def: String) = urls.firstOrNull { it.path("videoDefinition") == def }?.path("url")
                    val url = pick("DEF_1080p") ?: pick("DEF_AUTO") ?: pick("DEF_720p") ?: urls.firstOrNull()?.path("url") ?: return@mapNotNull null
                    ImdbVideo(
                        id = n.path("id").orEmpty(), name = name,
                        seconds = n["runtime"]?.jsonObject?.get("value")?.jsonPrimitive?.intOrNull,
                        thumbnail = n.path("thumbnail", "url"), url = url,
                    )
                }
                ImdbInfo(plot, rating, videos).also { cache[tt] = it }
            }
        }.getOrNull()
    }

    /**
     * IMDb's own "More like this" for a title (what imdb.com shows under it), in IMDb's order.
     * [ImdbSimilar.title] is the original title, which kino.pub search matches best.
     */
    suspend fun moreLikeThis(imdbNumericId: Long, n: Int = 24): List<ImdbSimilar> = withContext(Dispatchers.IO) {
        val tt = "tt" + imdbNumericId.toString().padStart(7, '0')
        runCatching {
            val q = """{ title(id: "$tt") { moreLikeThisTitles(first: $n) { edges { node { id
                titleText { text } originalTitleText { text } releaseYear { year } titleType { canHaveEpisodes } } } } } }"""
            val body = buildJsonObject { put("query", q) }.toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("https://caching.graphql.imdb.com/")
                .header("x-imdb-client-name", "imdb-web-next").post(body).build()
            http.newCall(req).execute().use { r ->
                val t = json.parseToJsonElement(r.body!!.string()).jsonObject["data"]!!.jsonObject["title"]!!.jsonObject
                (t["moreLikeThisTitles"]?.jsonObject?.get("edges") as? JsonArray).orEmpty().mapNotNull { e ->
                    val node = e.jsonObject["node"]?.jsonObject ?: return@mapNotNull null
                    ImdbSimilar(
                        tconst = node.path("id") ?: return@mapNotNull null,
                        title = node.path("originalTitleText", "text") ?: node.path("titleText", "text") ?: return@mapNotNull null,
                        year = node.path("releaseYear", "year")?.toIntOrNull(),
                        series = node.path("titleType", "canHaveEpisodes") == "true",
                    )
                }
            }
        }.onFailure { android.util.Log.w("denopub", "imdb: more like $tt failed: $it") }.getOrDefault(emptyList())
    }

    /**
     * IMDb "connections" that matter for watching: the original it remakes, its remakes and other
     * national versions, spin-offs (both ways), prequel/sequel. A remake rarely lists its sibling
     * remakes, so its original's versions are added too (one more call). Order: where it came from
     * first, then sequels, spin-offs, then versions by year. [ImdbLink.kind] is a Russian caption.
     */
    suspend fun related(imdbNumericId: Long): List<ImdbLink> = withContext(Dispatchers.IO) {
        val tt = "tt" + imdbNumericId.toString().padStart(7, '0')
        runCatching {
            val own = connections(tt)
            val origins = own.filter { it.first in setOf("remake_of", "version_of") }.map { it.second.tconst }.distinct().take(2)
            val siblings = origins.flatMap { o ->
                connections(o).filter { it.first in setOf("remade_as", "version_of", "spin_off") }
                    .map { (cat, l) -> (if (cat == "spin_off") cat else "version_of") to l }
            }
            val rank = listOf("remake_of", "spin_off_from", "follows", "followed_by", "spin_off", "version_of", "remade_as")
            (own + siblings)
                .filter { it.second.tconst != tt }
                .sortedWith(compareBy({ rank.indexOf(it.first) }, { if (it.first in setOf("version_of", "remade_as")) it.second.year ?: 9999 else 0 }))
                .distinctBy { it.second.tconst }
                .map { (cat, l) ->
                    l.copy(kind = when (cat) {
                        "remake_of" -> "оригинал"
                        "spin_off_from" -> "основа"
                        "follows" -> "предыдущий"
                        "followed_by" -> "продолжение"
                        "spin_off" -> "спин-офф"
                        "remade_as" -> "ремейк"
                        else -> "версия"
                    })
                }
                .take(40)
        }.onFailure { android.util.Log.w("denopub", "imdb: related $tt failed: $it") }.getOrDefault(emptyList())
    }

    private fun connections(tt: String): List<Pair<String, ImdbLink>> {
        val cats = listOf("spin_off", "spin_off_from", "remake_of", "remade_as", "version_of", "follows", "followed_by")
            .joinToString(",") { "\"$it\"" }
        val q = """{ title(id: "$tt") { connections(first: 60, filter: {categories: [$cats]}) { edges { node {
            category { id } associatedTitle { id titleText { text } originalTitleText { text } releaseYear { year } titleType { id } } } } } } }"""
        val body = buildJsonObject { put("query", q) }.toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url("https://caching.graphql.imdb.com/")
            .header("x-imdb-client-name", "imdb-web-next").post(body).build()
        return http.newCall(req).execute().use { r ->
            val t = json.parseToJsonElement(r.body!!.string()).jsonObject["data"]!!.jsonObject["title"]!!.jsonObject
            (t["connections"]?.jsonObject?.get("edges") as? JsonArray).orEmpty().mapNotNull { e ->
                val n = e.jsonObject["node"]?.jsonObject ?: return@mapNotNull null
                val a = n["associatedTitle"] as? JsonObject ?: return@mapNotNull null
                // Watchable things only: no video games, podcasts, shorts, episodes.
                if (a.path("titleType", "id") !in setOf("movie", "tvSeries", "tvMiniSeries", "tvMovie")) return@mapNotNull null
                val orig = a.path("originalTitleText", "text")
                val shown = a.path("titleText", "text")
                val cat = n.path("category", "id") ?: return@mapNotNull null
                cat to ImdbLink(
                    tconst = a.path("id") ?: return@mapNotNull null,
                    title = orig ?: shown ?: return@mapNotNull null,
                    alt = shown?.takeIf { it != orig },
                    year = a.path("releaseYear", "year")?.toIntOrNull(),
                    kind = "",
                )
            }
        }
    }

    private fun JsonObject.path(vararg keys: String): String? {
        var cur: JsonElement = this
        for (k in keys) cur = (cur as? JsonObject)?.get(k) ?: return null
        return if (cur is JsonNull) null else cur.jsonPrimitive.contentOrNull
    }
}
