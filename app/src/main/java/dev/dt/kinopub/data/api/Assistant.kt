package dev.dt.kinopub.data.api

import dev.dt.kinopub.data.prefs.LocalPrefs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** [screen] = titles on screen in order («открой первый»), [watching] = Continue, both as "Title (year)". */
@Serializable
data class AssistantQuestion(
    val text: String,
    val conversation: String? = null,
    val screen: List<String> = emptyList(),
    val watching: List<String> = emptyList(),
)

/** A title Claude proposed, checked against IMDb by the server; [imdb] is IMDb's rating. */
@Serializable
data class AssistantTitle(
    val tconst: String,
    val title: String,
    val original: String? = null,
    val year: Int? = null,
    val kind: String = "movie",
    val imdb: Double? = null,
    val reason: String = "",
)

/** [intent]: title (search the catalogue for [query]) | recommend | open (number [open] on screen) | chat. */
@Serializable
data class AssistantAnswer(
    val conversation: String,
    val intent: String,
    val reply: String = "",
    val query: String? = null,
    val open: Int? = null,
    val titles: List<AssistantTitle> = emptyList(),
)

class AssistantException(message: String) : IOException(message)

/**
 * Claude behind the search box, through the owner's movies service (tanaev.dev/movies, repo
 * deetan/movies, src/assistant.js). Claude runs there on the owner's subscription; the TV shows its rating
 * device key ([ImdbRater]). Cancelling the coroutine drops the request, and the server stops Claude.
 */
class Assistant(http: OkHttpClient, private val prefs: LocalPrefs) {
    // An answer with a few IMDb searches takes longer than the API client's 30 s; the server gives up at 75 s.
    private val http = http.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()
    

    suspend fun ask(q: AssistantQuestion): AssistantAnswer {
        val key = prefs.rateKey() ?: throw AssistantException(NOT_PAIRED)
        val call = http.newCall(
            Request.Builder().url("${ImdbRater.BASE}/api/assistant")
                .header("x-imdb-user", ImdbRater.USER)
                .header("x-rate-key", key)
                .post(json.encodeToString(AssistantQuestion.serializer(), q).toRequestBody("application/json".toMediaType()))
                .build(),
        )
        val (code, body) = call.await()
        if (code == 200) return parse(body)
        val err = runCatching { json.parseToJsonElement(body).jsonObject["code"]?.jsonPrimitive?.content }.getOrNull()
        throw AssistantException(message(err, code))
    }

    companion object {
        private const val NOT_PAIRED = "этот телевизор ещё не привязан: оцените любой фильм на IMDb и введите код"

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

        internal fun parse(body: String): AssistantAnswer = json.decodeFromString(AssistantAnswer.serializer(), body)

        internal fun message(code: String?, http: Int): String = when (code) {
            "DEVICE" -> NOT_PAIRED
            "NO_LOGIN" -> "на сервере нет входа в Claude"
            "ACCOUNT" -> "лимит аккаунта Claude исчерпан, пробую другой, повторите через минуту"
            "LIMIT" -> "на сегодня вопросы закончились"
            "TIMEOUT" -> "Claude думал слишком долго"
            else -> "сервер ответил ошибкой ($http)"
        }
    }
}

private suspend fun Call.await(): Pair<Int, String> = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) {
            val r = runCatching { response.use { it.code to it.body!!.string() } }
            if (cont.isActive) r.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
        }
    })
}
