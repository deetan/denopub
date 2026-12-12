package dev.dt.kinopub.data.api

import dev.dt.kinopub.data.auth.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class ApiException(val code: Int, message: String) : IOException(message)
class NotAuthorizedException : IOException("Not authorized")

/**
 * Thin hand-written client for the kino.watch API (kino.watch/api). No Retrofit: the API is small and
 * hand-rolled calls keep token refresh and query params explicit.
 */
class KinopubApi(
    private val http: OkHttpClient,
    private val tokens: TokenStore,
) : KinopubService {
    val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
    private val refreshLock = Mutex()

    // ---------- OAuth device flow ----------

    suspend fun requestDeviceCode(): DeviceCodeResponse = post(
        OAUTH_URL, mapOf("grant_type" to "device_code") + CLIENT, auth = false,
    )

    /** Returns tokens once the user confirmed the code, or null while still pending. */
    suspend fun pollDeviceToken(code: String): TokenResponse? {
        val r: TokenResponse = post(
            OAUTH_URL, mapOf("grant_type" to "device_token", "code" to code) + CLIENT,
            auth = false, allowErrorBody = true,
        )
        if (r.accessToken != null) {
            tokens.save(r.accessToken, r.refreshToken.orEmpty(), r.expiresIn)
            return r
        }
        if (r.error == "authorization_pending" || r.error == "slow_down") return null
        throw ApiException(400, r.error ?: "device_token failed")
    }

    private suspend fun refresh(): Boolean = refreshLock.withLock {
        val t = tokens.current() ?: return false
        if (!t.isExpired) return true
        val r: TokenResponse = post(
            TOKEN_URL,
            mapOf("grant_type" to "refresh_token", "refresh_token" to t.refresh) + CLIENT,
            auth = false, allowErrorBody = true,
        )
        if (r.accessToken == null) {
            tokens.clear()
            return false
        }
        tokens.save(r.accessToken, r.refreshToken ?: t.refresh, r.expiresIn)
        true
    }

    // ---------- Content ----------

    override suspend fun item(id: Long): Item = get<ItemResponse>("items/$id").item
    /** Docs say `items/fresh`; some live clients see only `items/new`. Try both. */
    override suspend fun fresh(type: String, page: Int): ItemsResponse =
        runCatching { get<ItemsResponse>("items/fresh", "type" to type, "page" to page) }
            .getOrElse { get("items/new", "type" to type, "page" to page) }
    override suspend fun hot(type: String): ItemsResponse = get("items/hot", "type" to type)
    suspend fun popular(type: String): ItemsResponse = get("items/popular", "type" to type)
    /** kino.pub's own trailer: a short-lived HLS link. Response shape varies (object or array). */
    suspend fun trailerUrl(id: Long): String? = runCatching {
        val root = get<kotlinx.serialization.json.JsonElement>("items/trailer", "id" to id)
        val obj = (root as? kotlinx.serialization.json.JsonArray)?.firstOrNull() ?: root
        val t = (obj as kotlinx.serialization.json.JsonObject)["trailer"] as? kotlinx.serialization.json.JsonObject ?: return null
        val files = (t["files"] as? kotlinx.serialization.json.JsonArray).orEmpty()
            .mapNotNull { it as? kotlinx.serialization.json.JsonObject }
        val best = files.maxByOrNull { (it["quality"]?.toString()?.filter(Char::isDigit)?.toIntOrNull() ?: 0) }
        (best?.get("url") ?: t["url"])?.let { (it as kotlinx.serialization.json.JsonPrimitive).content }
            ?.takeIf { it.startsWith("http") }
    }.getOrNull()

    override suspend fun items(type: String, year: String?, condition: String?, sort: String?, page: Int, perpage: Int): ItemsResponse =
        get("items", "type" to type, "year" to year, "conditions[]" to condition, "sort" to sort, "page" to page, "perpage" to perpage)
    override suspend fun search(q: String): ItemsResponse = get("items/search", "q" to q, "perpage" to 30)
    /** kino.pub's own "similar titles" for an item. */
    suspend fun similar(id: Long): List<Item> = get<ItemsResponse>("items/similar", "id" to id).items

    // ---------- Watching ----------

    /** `subscribed` splits serials into two disjoint lists; we want both. */
    override suspend fun watchingSerials(): List<WatchingSerial> =
        get<WatchingSerialsResponse>("watching/serials", "subscribed" to 1).items.map { it.copy(subscribed = true) } +
            get<WatchingSerialsResponse>("watching/serials", "subscribed" to 0).items
    override suspend fun watchingMovies(): List<WatchingMovie> =
        get<WatchingMoviesResponse>("watching/movies").items
    override suspend fun watching(id: Long): WatchingInfo =
        get<WatchingInfoResponse>("watching", "id" to id).item
    override suspend fun history(page: Int): List<HistoryEntry> =
        get<HistoryResponse>("history", "page" to page, "perpage" to 50).history

    /** [video] is the episode/part number, [season] only for serials. */
    override suspend fun markTime(id: Long, video: Int, timeSec: Int, season: Int?) {
        get<Unit>("watching/marktime", "id" to id, "video" to video, "time" to timeSec, "season" to season)
    }
    /**
     * Idempotent watched/unwatched: `status=1|0` turns the toggle into a set.
     * [video] null + [season] set = whole season; both null (movies) = every part.
     */
    override suspend fun setWatched(id: Long, watched: Boolean, season: Int?, video: Int?) {
        get<Unit>("watching/toggle", "id" to id, "season" to season, "video" to video, "status" to if (watched) 1 else 0)
    }

    /** Serials only: kino.pub's "Я смотрю" subscription. Toggles — never retry blindly. */
    override suspend fun toggleWatchlist(id: Long): Boolean {
        val r = get<ToggleWatchlistResponse>("watching/togglewatchlist", "id" to id)
        val w = r.watching?.toString()?.trim('"')
        return w == "true" || w == "1"
    }

    /** Removes the title from kino.pub history, which also drops it from "continue". */
    override suspend fun clearHistory(itemId: Long) {
        post<Unit>(url("history/clear-for-item", "id" to itemId), emptyMap())
    }

    // ---------- Bookmarks (wishlist lives in a folder) ----------

    override suspend fun bookmarkFolders(): List<BookmarkFolder> =
        get<BookmarkFoldersResponse>("bookmarks").items
    override suspend fun bookmarkItems(folder: Long, page: Int): ItemsResponse =
        get("bookmarks/$folder", "page" to page)
    override suspend fun createBookmarkFolder(title: String): BookmarkFolder? =
        post<BookmarkFolderCreated>(url("bookmarks/create"), mapOf("title" to title)).folder
    override suspend fun itemFolders(item: Long): List<BookmarkFolder> =
        get<ItemFoldersResponse>("bookmarks/get-item-folders", "item" to item).folders
    override suspend fun removeBookmark(item: Long, folder: Long) {
        val r = post<kotlinx.serialization.json.JsonElement>(url("bookmarks/remove-item"), mapOf("item" to "$item", "folder" to "$folder"))
        android.util.Log.i("denopub", "bookmarks/remove-item $item from $folder -> $r")
    }
    override suspend fun addBookmark(item: Long, folder: Long) {
        post<Unit>(url("bookmarks/add"), mapOf("item" to "$item", "folder" to "$folder"))
    }

    // ---------- Device ----------

    suspend fun streamingTypes(): List<StreamingType> =
        get<StreamingTypesResponse>("references/streaming-type").items

    suspend fun deviceInfo(): DeviceInfo = get<DeviceInfoResponse>("device/info").device

    suspend fun notifyDevice(title: String, hardware: String, software: String) {
        post<Unit>(url("device/notify"), mapOf("title" to title, "hardware" to hardware, "software" to software))
    }

    /** Ask kinopub to serve HEVC / 4K / HDR files and multi-audio HLS to this device. */
    suspend fun saveDeviceSettings(deviceId: Long, settings: Map<String, String>) {
        post<Unit>(url("device/$deviceId/settings"), settings)
    }

    /** Live TV channels (sport). `current` is always empty — the guide comes from XMLTV. */
    suspend fun tvChannels(): List<TvChannel> = get<TvResponse>("tv").channels

    // ---------- plumbing ----------

    private fun url(path: String, vararg q: Pair<String, Any?>): HttpUrl =
        API_URL.toHttpUrl().newBuilder().addPathSegments(path).apply {
            q.forEach { (k, v) -> if (v != null) addQueryParameter(k, v.toString()) }
        }.build()

    private suspend inline fun <reified T> get(path: String, vararg q: Pair<String, Any?>): T =
        exec(Request.Builder().url(url(path, *q)).get(), auth = true, allowErrorBody = false)

    private suspend inline fun <reified T> post(
        url: Any, form: Map<String, String>, auth: Boolean = true, allowErrorBody: Boolean = false,
    ): T {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        val httpUrl = if (url is HttpUrl) url else url.toString().toHttpUrl()
        return exec(Request.Builder().url(httpUrl).post(body), auth, allowErrorBody)
    }

    private suspend inline fun <reified T> exec(
        builder: Request.Builder, auth: Boolean, allowErrorBody: Boolean,
    ): T = withContext(Dispatchers.IO) {
        if (auth) {
            if (!refresh()) throw NotAuthorizedException()
            builder.header("Authorization", "Bearer ${tokens.current()!!.access}")
        }
        val request = builder.build()
        val (code, text) = throttled(request)
        run {
            if (code == 401) throw NotAuthorizedException()
            // An HTML page instead of JSON = kino.pub's web server is down or mid-maintenance (seen
            // 2026-11-08: nginx "404 Not Found" on the token refresh). Never show raw HTML.
            if (text.trimStart().startsWith("<") || code in 500..599) throw ApiException(code, "kino.watch не отвечает (HTTP $code), попробуйте позже")
            if (code == 429) throw ApiException(429, "kino.watch: слишком много запросов, попробуйте через минуту")
            if (code !in 200..299 && !allowErrorBody) throw ApiException(code, text.take(300))
            if (T::class == Unit::class) Unit as T else json.decodeFromString<T>(text)
        }
    }

    /**
     * Every kino.pub call goes through here. kino.pub answers 429 "Rate limit exceeded" to bursts,
     * and waking the TV after a night fired one (Home reload: a /watching per Continue candidate +
     * kids classification + a stale recommendations rebuild with its searches), so the owner's
     * next OK on a card failed. So: at most [MAX_CALLS] at once; calls made inside [background]
     * share only [MAX_BACKGROUND] of those, so a tap never queues behind a rebuild; a 429 makes
     * every call wait out a shared cooldown and is retried (a 429 was not applied, so even
     * toggles are safe to resend).
     */
    private suspend fun throttled(request: Request): Pair<Int, String> {
        val bg = kotlin.coroutines.coroutineContext[Background.Key] != null
        repeat(RETRIES_429 + 1) { attempt ->
            val wait = coolUntil - System.currentTimeMillis()
            if (wait > 0) kotlinx.coroutines.delay(wait)
            down.check()
            val (code, text) = if (bg) bgGate.withPermit { gate.withPermit { guarded(request) } } else gate.withPermit { guarded(request) }
            if (code != 429 || attempt == RETRIES_429) return code to text
            val pause = 3_000L shl attempt // 3, 6, 12 s
            coolUntil = maxOf(coolUntil, System.currentTimeMillis() + pause)
            android.util.Log.w("denopub", "kino.pub 429 on ${request.url.encodedPath} (bg=$bg), retry in ${pause / 1000} s")
        }
        error("unreachable")
    }

    /** [call] with the outage breaker: 5xx / HTML / timeout count as "down", other answers reset it. */
    private fun guarded(request: Request): Pair<Int, String> {
        down.check() // the pause may have started while this call waited for a permit
        val r = try {
            call(request)
        } catch (e: java.io.InterruptedIOException) { // timeouts (SocketTimeoutException is one)
            down.onDown("timeout")
            throw e
        }
        when {
            DownBreaker.isDown(r.first, r.second) -> down.onDown("HTTP ${r.first}")
            r.first != 429 -> down.onSuccess()
        }
        return r
    }

    private val down = DownBreaker()

    private fun call(request: Request): Pair<Int, String> =
        http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }

    private val gate = Semaphore(MAX_CALLS)
    private val bgGate = Semaphore(MAX_BACKGROUND)
    @Volatile private var coolUntil = 0L

    /** Marks calls as background work (Continue checks, kids flags, recommendations). */
    object Background : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
        object Key : kotlin.coroutines.CoroutineContext.Key<Background>
    }

    companion object {
        private const val MAX_CALLS = 4
        private const val MAX_BACKGROUND = 2
        private const val RETRIES_429 = 3

        /** Runs [block] with its kino.pub calls in the background lane. */
        suspend fun <T> background(block: suspend kotlinx.coroutines.CoroutineScope.() -> T): T =
            withContext(Background, block)

        // kino.pub moved to kino.watch (2026-11); kino.watch serves the same API under /api (same
        // errors, same tokens). api.service-kp.com and the mirrors share its backend and fail in
        // step with it (502s, 2026-12-12), so there is no fallback host. See docs/kinopub-api.md.
        const val API_URL = "https://kino.watch/api/v1/"
        const val OAUTH_URL = "https://kino.watch/api/oauth2/device"
        const val TOKEN_URL = "https://kino.watch/api/oauth2/token"

        // Public client credentials of the open-source Kodi plugin; kinopub lists the device
        // under this client. See docs/kinopub-api.md.
        private val CLIENT = mapOf(
            "client_id" to "xbmc",
            "client_secret" to "cgg3gtifu46urtfp2zp1nqtba0k2ezxh",
        )
    }
}
