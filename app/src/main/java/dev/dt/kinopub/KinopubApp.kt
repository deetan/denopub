package dev.dt.kinopub

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dev.dt.kinopub.data.Repository
import dev.dt.kinopub.data.api.KinopubApi
import dev.dt.kinopub.data.auth.DeviceRegistration
import dev.dt.kinopub.data.auth.TokenStore
import dev.dt.kinopub.data.prefs.LocalPrefs
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch

/** Manual DI: one process-wide container, no framework. */
class KinopubApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.http })) }
            .build()
}

class AppContainer(app: Application) {
    /** For writes that must survive the screen that started them (progress on exit). */
    val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
        })
        .build()
    /**
     * Video/audio segments: a stalled read gives up after 8 s so ExoPlayer retries the segment
     * while the buffer still has content (the API client's 30 s let it drain into a freeze).
     */
    val media: OkHttpClient = http.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    val tokens = TokenStore(app)
    val api = KinopubApi(http, tokens)
    val prefs = LocalPrefs(app)
    val repository = Repository(api, prefs, app.filesDir, scope = appScope, exportDir = app.getExternalFilesDir(null)).also { repo ->
        // Positions kino.watch refused earlier (outage) go out after any call it answers, and at start.
        api.onSuccess = repo::flushSoon
        appScope.launch { repo.flushOutbox() }
    }
    val registration = DeviceRegistration(api)

    val watchNext = dev.dt.kinopub.system.WatchNext(app)
    val imdb = dev.dt.kinopub.data.api.ImdbClient(http)
    val rater = dev.dt.kinopub.data.api.ImdbRater(http, prefs)
    val assistant = dev.dt.kinopub.data.api.Assistant(http, prefs)
    val skips = dev.dt.kinopub.data.api.SkipSegments(http)
    val sport = dev.dt.kinopub.data.Sport(api, http, app.filesDir)
    val updater = dev.dt.kinopub.system.Updater(app, http)
    val art = dev.dt.kinopub.data.ArtCatalog(app, http)
    val weather = dev.dt.kinopub.data.Weather(http, app.filesDir)
    val recs = dev.dt.kinopub.data.Recommender(api, dev.dt.kinopub.data.api.MoviesRecs(http), app.filesDir, appScope)
        .also { repository.onTitleWatched = it::watched }

    /** A "resume this" request from a deep link (Google TV Continue watching row). */
    val pendingPlay = kotlinx.coroutines.flow.MutableStateFlow<dev.dt.kinopub.data.ResumeTarget?>(null)

    /** Splash stays up until the first real screen has content (Home data or the login code). */
    val uiReady = kotlinx.coroutines.flow.MutableStateFlow(false)
}
