package dev.dt.kinopub.ui.details

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import dev.dt.kinopub.AppContainer
import dev.dt.kinopub.data.ResumeTarget
import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.data.api.Video
import dev.dt.kinopub.ui.common.ActionMenu
import dev.dt.kinopub.ui.common.MenuAction
import dev.dt.kinopub.ui.common.ProgressLine
import dev.dt.kinopub.ui.common.RateDialog
import dev.dt.kinopub.ui.common.formatMinutes
import dev.dt.kinopub.ui.common.splitTitle
import dev.dt.kinopub.ui.theme.K
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/**
 * Title card. One primary action (resume/play) focused; next to it the state toggles that sync
 * with kino.pub: wishlist, "watching", watched. Long-press an episode for per-episode actions.
 */
@Composable
fun DetailsScreen(
    c: AppContainer,
    id: Long,
    onPlay: (ResumeTarget) -> Unit,
    onBack: () -> Unit,
    onTrailer: (url: String, title: String) -> Unit,
    onOpen: (Long) -> Unit = {},
) {
    var item by remember { mutableStateOf<Item?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var wishlisted by remember { mutableStateOf<Boolean?>(null) }
    var watching by remember { mutableStateOf(false) } // on the Continue row; read together with [item]
    var message by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<Pair<String, List<MenuAction>>?>(null) }
    var showPlot by remember { mutableStateOf(false) }
    var reloads by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val playFocus = remember { FocusRequester() }
    val trailerFocus = remember { FocusRequester() }

    // Load (and re-read after every write). If kino.pub is down, keep retrying — 5 s, 10 s … 1 min —
    // but only while the app is on screen (no fetching with the TV off).
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(id, reloads) {
        var wait = 5_000L
        while (true) {
            try {
                val loaded = c.repository.item(id)
                watching = c.repository.isOnContinue(loaded)
                item = loaded; error = null; break
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "kino.watch не отвечает"
                if (item != null) break // a failed re-read keeps the page as it was
            }
            delay(wait); wait = minOf(wait * 2, 60_000L)
            lifecycle.currentStateFlow.first { st -> st.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }
        }
    }
    LaunchedEffect(id) { wishlisted = runCatching { c.repository.isInWishlist(id) }.getOrNull() }
    // Every bookmark folder with this title's membership; null (not loaded / failed) or a single
    // folder → the plain wishlist toggle.
    var lists by remember { mutableStateOf<List<dev.dt.kinopub.data.ListState>?>(null) }
    LaunchedEffect(id) { lists = runCatching { c.repository.listsFor(id) }.getOrNull() }
    // Extra info: English plot + trailers from IMDb, and kino.pub's own trailer.
    var imdb by remember { mutableStateOf<dev.dt.kinopub.data.api.ImdbInfo?>(null) }
    var kpTrailer by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(item?.imdb) { item?.imdb?.let { imdb = c.imdb.info(it) } }
    // The owner's own IMDb rating (public profile); the button next to "watched" changes it.
    var myRating by remember { mutableStateOf<Int?>(null) }
    var rating by remember { mutableStateOf(false) }
    LaunchedEffect(item?.imdb) { item?.imdb?.let { myRating = c.rater.myRating(dev.dt.kinopub.data.api.ImdbRater.tconst(it)) } }
    LaunchedEffect(id) { kpTrailer = runCatching { c.api.trailerUrl(id) }.getOrNull() }
    // «Похожие» at the bottom (movies) or after the episodes (serials): IMDb's "More like this"
    // (owner prefers it to kino.pub's), each found on kino.pub; titles kino.pub lacks are skipped.
    // Posters appear in IMDb's order as they're matched. No IMDb id / nothing found → kino.pub's.
    var similar by remember { mutableStateOf<List<Item>>(emptyList()) }
    LaunchedEffect(item?.imdb != null) {
        val cur = item ?: return@LaunchedEffect
        fun ok(s: Item) = s.id != id && !s.type.equals("3D", true)
        val fromImdb = cur.imdb?.let { c.imdb.moreLikeThis(it) }.orEmpty()
        if (fromImdb.isNotEmpty()) {
            val found = arrayOfNulls<Item>(fromImdb.size)
            kotlinx.coroutines.coroutineScope {
                fromImdb.forEachIndexed { i, r ->
                    launch {
                        found[i] = c.recs.kinopubFor(r.tconst, r.title, r.year)?.takeIf(::ok)
                        similar = found.filterNotNull().distinctBy { s -> s.id }
                    }
                }
            }
            c.recs.saveMapping()
            android.util.Log.i("denopub", "similar ${cur.imdb}: imdb ${fromImdb.size} -> kino.pub ${similar.size}")
        }
        if (similar.isEmpty()) similar = runCatching { c.api.similar(id) }.getOrDefault(emptyList())
            .filter(::ok).distinctBy { s -> s.id }.take(24)
    }

    // «Оригинал и версии»: IMDb connections (original ↔ remakes/national versions, spin-offs,
    // prequel/sequel), each found on kino.pub like «Похожие»; captions say how it's related.
    var related by remember { mutableStateOf<List<Pair<Item, String>>>(emptyList()) }
    LaunchedEffect(item?.imdb != null) {
        val cur = item ?: return@LaunchedEffect
        val links = cur.imdb?.let { c.imdb.related(it) }.orEmpty()
        if (links.isEmpty()) return@LaunchedEffect
        val found = arrayOfNulls<Pair<Item, String>>(links.size)
        kotlinx.coroutines.coroutineScope {
            links.forEachIndexed { i, l ->
                launch {
                    found[i] = c.recs.kinopubFor(l.tconst, l.title, l.year, l.alt)
                        ?.takeIf { s -> s.id != id && !s.type.equals("3D", true) }?.let { s -> s to l.kind }
                    related = found.filterNotNull().distinctBy { p -> p.first.id }
                }
            }
        }
        c.recs.saveMapping()
        android.util.Log.i("denopub", "related ${cur.imdb}: imdb ${links.size} -> kino.pub ${related.size}")
    }

    // Set by a "mark watched" write; once the re-read item is fully watched, offer an IMDb rating
    // (always — if he rated it before, the dialog shows that rating and Back keeps it).
    var rateIfDone by remember { mutableStateOf(false) }

    /**
     * Run a kino.pub write, show a confirmation, re-read the item so statuses are real.
     * [watched] = this write marks something watched (→ maybe the rating prompt).
     */
    fun act(done: String, watched: Boolean = false, block: suspend () -> Unit) {
        scope.launch {
            val ok = runCatching { block() }
            message = ok.fold({ done }, { "Не получилось: ${it.message}" })
            if (watched && ok.isSuccess) rateIfDone = true
            reloads++
            delay(2_500)
            message = null
        }
    }

    val it = item ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val err = error
            if (err == null) Text("Загрузка…", color = K.muted)
            else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(err.take(200), color = K.badge, maxLines = 3)
                Text("Пробую ещё раз сам…", color = K.muted, style = MaterialTheme.typography.labelMedium)
                val retry = remember { FocusRequester() }
                Button(onClick = { error = null; reloads++ }, modifier = Modifier.focusRequester(retry)) { Text("Повторить") }
                LaunchedEffect(Unit) { repeat(10) { if (runCatching { retry.requestFocus() }.isSuccess) return@LaunchedEffect; delay(50) } }
            }
        }
        return
    }
    val resume = remember(it) { resumeTarget(it) }
    val fullyWatched = remember(it) { isFullyWatched(it) }
    val audio = remember(it) { audioLabels(videoToPlay(it, resume)?.audios.orEmpty()) }
    LaunchedEffect(it.id) { runCatching { playFocus.requestFocus() } }
    LaunchedEffect(it) {
        if (!rateIfDone) return@LaunchedEffect
        rateIfDone = false
        if (fullyWatched && it.imdb != null) rating = true // shows his current rating if any
    }

    var season by remember(it.id) { mutableStateOf(resume?.season ?: it.seasons.firstOrNull()?.number) }
    val (titleRu, titleOrig) = splitTitle(it.title)

    menu?.let { (t, actions) -> ActionMenu(t, actions) { menu = null } }
    if (showPlot) PlotDialog(titleRu, it.plot, imdb?.plot, audio) { showPlot = false }
    val imdbId = it.imdb
    if (rating && imdbId != null) RateDialog(c, imdbId, titleRu, myRating) { v -> rating = false; if (v != null) myRating = v }

    fun episodeMenu(s: Int, e: Video) {
        val watched = e.watching?.status == 1
        menu = "S$s·E${e.number} · ${e.title.orEmpty()}" to listOf(
            MenuAction("Смотреть с начала") { onPlay(ResumeTarget(it.id, s, e.number, 0)) },
            if (watched) MenuAction("Снять отметку «просмотрено»") { act("Отметка снята") { c.repository.setEpisodeWatched(it.id, s, e.number, false) } }
            else MenuAction("Отметить просмотренной") { act("Отмечено", watched = true) { c.repository.setEpisodeWatched(it.id, s, e.number, true) } },
            MenuAction("Отметить все до этой включительно", "предыдущие сезоны тоже") {
                act("Отмечено до S$s·E${e.number}", watched = true) {
                    it.seasons.filter { x -> x.number < s }.forEach { x -> c.repository.setSeasonWatched(it.id, x.number, true) }
                    it.seasons.first { x -> x.number == s }.episodes.filter { x -> x.number <= e.number && x.watching?.status != 1 }
                        .forEach { x -> c.repository.setEpisodeWatched(it.id, s, x.number, true) }
                }
            },
            MenuAction("Отметить сезон $s просмотренным") { act("Сезон $s отмечен", watched = true) { c.repository.setSeasonWatched(it.id, s, true) } },
        )
    }

    // Serials: the episode list (with «Похожие» as its last item) only gets the height left under
    // the header — with poster, plot and trailers that was one or two rows (owner, 2026-12-08:
    // "практически вообще невозможно увидеть список всех серий"). While focus is anywhere below the
    // action row (seasons, episodes, poster rows) the poster and plot fold into one title line.
    // Serials have no trailer row at all (owner: "убери там трейлеры"); movies keep it.
    val serial = it.seasons.isNotEmpty()
    var belowFocused by remember { mutableStateOf(false) }
    val folded = serial && belowFocused
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize()
                // Movies scroll as a whole, so the similar row below can come into view. Serials
                // can't (the episode list is lazy); their similar row is the list's last item.
                .then(if (it.seasons.isEmpty()) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier)
                .padding(horizontal = K.screenPadH, vertical = K.screenPadV),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (folded) Text(
                listOfNotNull(titleRu, it.year?.toString()).joinToString("  ·  "),
                style = MaterialTheme.typography.titleLarge, color = K.text, maxLines = 1,
            )
            if (!folded) {
            // Header: poster + facts + plot
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                AsyncImage(
                    it.posters?.big ?: it.posters?.medium, null,
                    Modifier.width(110.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)).background(K.surface),
                    contentScale = ContentScale.Crop,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(titleRu, style = MaterialTheme.typography.headlineSmall, color = K.text, maxLines = 1)
                    Text(
                        listOfNotNull(
                            titleOrig,
                            it.year?.toString(),
                            it.imdbRating?.let { r -> "IMDb %.1f".format(r) },
                            it.kinopoiskRating?.let { r -> "КП %.1f".format(r) },
                            it.quality?.let { q -> if (q >= 2160) "4K" else "${q}p" },
                        ).joinToString("  ·  "),
                        style = MaterialTheme.typography.titleMedium, color = K.muted, maxLines = 1,
                    )
                    if (it.genres.isNotEmpty()) {
                        Text(it.genres.mapNotNull { g -> g.title }.joinToString(", "), style = MaterialTheme.typography.labelMedium, color = K.muted)
                    }
                    // Not focusable; what doesn't fit is in the full-text dialog (OK on the plot).
                    // Serials get one line: their header shares the screen with the episodes.
                    if (audio.isNotEmpty()) Text(
                        "Озвучка: " + audio.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium, color = K.text.copy(alpha = 0.85f),
                        maxLines = if (serial) 1 else 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (it.plot != null || imdb?.plot != null) {
                        // Truncated here; focus it (↑ from the buttons) and press OK for the full text.
                        androidx.tv.material3.Surface(
                            onClick = { showPlot = true },
                            colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(
                                containerColor = Color.Transparent,
                                focusedContainerColor = K.surfaceHi,
                            ),
                            scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1f),
                            shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                        ) {
                            Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                it.plot?.let { p ->
                                    Text(p, style = MaterialTheme.typography.bodyMedium, color = K.text.copy(alpha = 0.85f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                                imdb?.plot?.let { p ->
                                    Text("IMDb · $p", style = MaterialTheme.typography.bodyMedium, color = K.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
            }

            // Actions: primary first (focused), then toggles that write to kino.pub
            val r = resume
            val hasTrailers = !serial && (kpTrailer != null || !imdb?.videos.isNullOrEmpty())
            // ↓ from the actions goes to the trailers row (geometry alone skipped it to seasons).
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.focusProperties { if (hasTrailers) down = trailerFocus },
            ) {
                Button(
                    onClick = { onPlay(r ?: ResumeTarget(it.id, it.seasons.firstOrNull()?.number, 1, 0)) },
                    modifier = Modifier.focusRequester(playFocus),
                ) {
                    Text(
                        when {
                            r == null -> "Смотреть"
                            r.season != null && r.startSec > 0 -> "Продолжить S${r.season}·E${r.episode} с ${formatMinutes(r.startSec)}"
                            r.season != null -> "Смотреть S${r.season}·E${r.episode}"
                            r.startSec > 0 -> "Продолжить с ${formatMinutes(r.startSec)}"
                            else -> "Смотреть"
                        },
                    )
                }
                val ls = lists?.takeIf { l -> l.size > 1 }
                OutlinedButton(onClick = {
                    if (ls != null) {
                        // Several kino.pub lists: pick one, ✓ = it's there, OK toggles (the site's dropdown).
                        menu = "Списки · $titleRu" to ls.map { l ->
                            MenuAction(
                                (if (l.inIt) "✓  " else "+  ") + l.title,
                                if (l.inIt) "OK — убрать из этого списка" else "OK — добавить в этот список",
                            ) {
                                act(if (l.inIt) "Убрано из «${l.title}»" else "Добавлено в «${l.title}»") {
                                    c.repository.setInList(it.id, l.id, !l.inIt)
                                    val fresh = c.repository.listsFor(it.id)
                                    lists = fresh
                                    wishlisted = fresh.firstOrNull()?.inIt
                                }
                            }
                        }
                    } else {
                        val on = wishlisted != true
                        act(if (on) "Добавлено в вишлист" else "Убрано из вишлиста") { wishlisted = c.repository.setWishlisted(it.id, on) }
                    }
                }) {
                    Text(
                        when {
                            ls == null -> if (wishlisted == true) "В вишлисте ✓" else "В вишлист"
                            ls.any { l -> l.inIt } -> "В " + ls.filter { l -> l.inIt }.joinToString { l -> "«${l.title}»" } + " ✓"
                            else -> "В список…"
                        },
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(onClick = {
                    act(if (watching) "Убрано из «Продолжить»" else "Добавлено в «Продолжить»") {
                        if (watching) c.repository.removeFromContinue(it.id) else c.repository.setWatching(it, true)
                    }
                }) { Text(if (watching) "Смотрю ✓" else "Начал смотреть") }
                OutlinedButton(onClick = {
                    act(if (fullyWatched) "Отметка снята" else "Отмечено просмотренным", watched = !fullyWatched) { c.repository.setItemWatched(it, !fullyWatched) }
                }) { Text(if (fullyWatched) "Просмотрено ✓" else "Отметить просмотренным") }
                if (imdbId != null) OutlinedButton(onClick = { rating = true }) {
                    Text(myRating?.let { r -> "Моя оценка ★ $r" } ?: "Оценить на IMDb")
                }
            }

            // Trailers: kino.pub's + IMDb's (trailers and teasers, newest first as IMDb lists them).
            val trailers = buildList {
                kpTrailer?.let { add(TrailerChip("Трейлер · kino.watch", null, it)) }
                imdb?.videos?.forEach { v -> add(TrailerChip(v.name, v.seconds, v.url)) }
            }
            if (hasTrailers && trailers.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    // Room for the focus zoom: without it the focused chip is clipped by the row.
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    itemsIndexed(trailers, key = { _, t -> t.url }) { i, t ->
                        OutlinedButton(
                            onClick = { onTrailer(t.url, "$titleRu — ${t.name}") },
                            modifier = if (i == 0) Modifier.focusRequester(trailerFocus) else Modifier,
                        ) {
                            Text("▶ ${shortTrailerName(t.name)}" + (t.seconds?.let { s -> " · ${s / 60}:${"%02d".format(s % 60)}" } ?: ""), maxLines = 1)
                        }
                    }
                }
            }

            // Seasons → episodes. Everything from here down folds the header away while focused.
            if (serial) Column(
                Modifier.onFocusChanged { f -> belowFocused = f.hasFocus },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // One requester per chip, attached always: moving a requester onto the chip that
                // just took focus changed its modifier chain and dropped focus (see gotchas).
                val seasonFocus = remember(it.id) { it.seasons.associate { s -> s.number to FocusRequester() } }
                val chipsState = androidx.compose.foundation.lazy.rememberLazyListState()
                LaunchedEffect(it.id) {
                    val i = it.seasons.indexOfFirst { s -> s.number == season }
                    if (i > 0) chipsState.scrollToItem(i)
                }
                LazyRow(
                    state = chipsState,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    // Room for the focus zoom: without it the focused chip is clipped by the row.
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    // Coming down from the actions lands on the selected season, not the nearest chip.
                    modifier = Modifier.focusRestorer(seasonFocus[season] ?: FocusRequester.Default),
                ) {
                    items(it.seasons, key = { s -> s.number }) { s ->
                        val left = s.episodes.count { e -> e.watching?.status != 1 }
                        val seen = s.episodes.size - left
                        val label = "Сезон ${s.number}" + when {
                            left == 0 -> " ✓"
                            seen > 0 -> " · $seen/${s.episodes.size}"
                            else -> ""
                        }
                        // Moving across the chips switches the list below (no OK needed).
                        val chip = Modifier
                            .focusRequester(seasonFocus.getValue(s.number))
                            .onFocusChanged { f -> if (f.isFocused) season = s.number }
                        // Long-press: mark the whole season watched (or unwatched if it already is).
                        val toggleSeason = {
                            val done = left == 0
                            act(if (done) "Сезон ${s.number}: отметка снята" else "Сезон ${s.number} просмотрен", watched = !done) {
                                c.repository.setSeasonWatched(it.id, s.number, !done)
                            }
                        }
                        // Focus selects the season, so the chip's structure must not change with it: one
                        // OutlinedButton (same border) for every chip, only the colors differ. Swapping
                        // in a Button disposed the focused chip and focus fell back to «Смотреть».
                        OutlinedButton(
                            onClick = { season = s.number }, onLongClick = toggleSeason, modifier = chip,
                            colors = if (s.number == season) androidx.tv.material3.ButtonDefaults.colors() else androidx.tv.material3.OutlinedButtonDefaults.colors(),
                        ) { Text(label) }
                    }
                }
                // Episodes: one row of 16:9 stills (~4½ on screen at 1080p), like Natapub (owner,
                // 2026-12-12: "второе"). Entering the row lands on the episode to resume (ДАЛЕЕ badge).
                val episodes = it.seasons.firstOrNull { s -> s.number == season }?.episodes.orEmpty()
                val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                val epsState = androidx.compose.foundation.lazy.rememberLazyListState()
                val resumeFocus = remember { FocusRequester() }
                val resumeIdx = episodes.indexOfFirst { e -> resume?.season == season && e.number == resume?.episode }
                // A new season starts its row over, one card before the resume episode (else the first);
                // an off-screen card isn't composed and couldn't take focus.
                LaunchedEffect(season, resume) { epsState.scrollToItem((resumeIdx - 1).coerceAtLeast(0)) }
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (episodes.isNotEmpty()) item("eps") {
                        LazyRow(
                            state = epsState,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = if (resumeIdx >= 0) Modifier.focusRestorer(resumeFocus) else Modifier,
                        ) {
                            items(episodes, key = { e -> e.id }) { e ->
                                val isResume = resume?.season == season && resume?.episode == e.number
                                EpisodeStill(
                                    e,
                                    isResume = isResume,
                                    focus = if (isResume) resumeFocus else null,
                                    onClick = { onPlay(ResumeTarget(it.id, season, e.number, resumeSec(e))) },
                                    // Long-press: toggle "просмотрено" right away (no menu).
                                    onLongClick = {
                                        season?.let { s ->
                                            val watched = e.watching?.status == 1
                                            act(if (watched) "S$s·E${e.number}: отметка снята" else "S$s·E${e.number} просмотрена", watched = !watched) {
                                                c.repository.setEpisodeWatched(it.id, s, e.number, !watched)
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                    if (related.isNotEmpty()) item("related") { RelatedRow(related, onOpen, Modifier.padding(top = 16.dp)) }
                    if (similar.isNotEmpty()) item("similar") { SimilarRow(similar, onOpen, Modifier.padding(top = 16.dp)) }
                }
            } else {
                if (related.isNotEmpty()) RelatedRow(related, onOpen)
                if (similar.isNotEmpty()) SimilarRow(similar, onOpen)
            }
        }
        message?.let {
            Text(
                it, color = K.text, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                    .background(K.surfaceHi, RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

/** «Похожие»: kino.pub's similar titles as small posters; OK opens that title's card. */
@Composable
private fun SimilarRow(items: List<Item>, onOpen: (Long) -> Unit, modifier: Modifier = Modifier) =
    PosterRow("Похожие", items.map { s -> s to listOfNotNull(s.year?.toString(), s.imdbRating?.let { r -> "IMDb %.1f".format(r) }).joinToString(" · ") }, onOpen, modifier)

/** «Оригинал и версии»: caption = how it's related («оригинал · 2019», «спин-офф · 2017»). */
@Composable
private fun RelatedRow(items: List<Pair<Item, String>>, onOpen: (Long) -> Unit, modifier: Modifier = Modifier) =
    PosterRow("Оригинал и версии", items.map { (s, kind) -> s to listOfNotNull(kind, s.year?.toString()).joinToString(" · ") }, onOpen, modifier)

@Composable
private fun PosterRow(title: String, items: List<Pair<Item, String>>, onOpen: (Long) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = K.text)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(K.cardGap),
            // Room for the focus zoom.
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        ) {
            items(items, key = { p -> p.first.id }) { (s, caption) ->
                dev.dt.kinopub.ui.common.PosterCard(
                    title = splitTitle(s.title).first,
                    image = s.posters?.medium,
                    subtitle = caption,
                    onClick = { onOpen(s.id) },
                    width = 110.dp,
                    serial = s.isSerial,
                )
            }
        }
    }
}

private data class TrailerChip(val name: String, val seconds: Int?, val url: String)

/** "Silo | Official Trailer - Season 2" → "Трейлер S2"; keeps chips short enough to fit a row. */
private fun shortTrailerName(raw: String): String {
    if (raw.contains("kino.watch")) return raw
    val n = raw.substringAfterLast(" | ")
    val season = Regex("Season (\\d+)", RegexOption.IGNORE_CASE).find(n)?.groupValues?.get(1)
    val kind = when {
        n.contains("teaser", true) -> "Тизер"
        n.contains("trailer", true) || n.contains("трейлер", true) -> "Трейлер"
        else -> n.take(18)
    }
    return kind + (season?.let { " S$it" } ?: "")
}

/** kino.pub's marktime stores time without changing status, so "in progress" = time > 0, not finished. */
private fun resumeSec(v: Video): Int = v.watching?.takeIf { it.status != 1 }?.time ?: 0

/**
 * One episode as a 16:9 still (kino.pub's thumbnail): ✓ when watched, a progress line when started,
 * «ДАЛЕЕ» on the one to resume; "5. Title" and the state (просмотрена / осталось … / length) under it.
 * No zoom on focus (the row would clip it): a border instead. Long-press toggles watched.
 */
@Composable
private fun EpisodeStill(e: Video, isResume: Boolean, focus: FocusRequester?, onClick: () -> Unit, onLongClick: () -> Unit) {
    val watched = e.watching?.status == 1
    val sec = resumeSec(e)
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.width(EPISODE_W), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.tv.material3.Card(
            onClick = onClick,
            onLongClick = onLongClick,
            shape = androidx.tv.material3.CardDefaults.shape(shape),
            border = androidx.tv.material3.CardDefaults.border(
                focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(3.dp, K.accent), shape = shape),
            ),
            scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1f),
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                .then(if (focus != null) Modifier.focusRequester(focus) else Modifier),
        ) {
            Box(Modifier.fillMaxSize().background(K.surfaceHi)) {
                AsyncImage(e.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (isResume) Text(
                    "ДАЛЕЕ", style = MaterialTheme.typography.labelMedium, color = K.onAccent,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                        .clip(RoundedCornerShape(4.dp)).background(K.accent).padding(horizontal = 6.dp, vertical = 1.dp),
                )
                if (watched) Text(
                    "✓", style = MaterialTheme.typography.labelMedium, color = K.onAccent,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .clip(RoundedCornerShape(4.dp)).background(K.accent).padding(horizontal = 6.dp, vertical = 1.dp),
                )
                if (!watched && sec > 0 && e.duration > 0) {
                    ProgressLine(sec.toFloat() / e.duration, Modifier.align(Alignment.BottomStart), height = 3.dp)
                }
            }
        }
        Text(
            "${e.number}. ${e.title?.takeIf { t -> t.isNotBlank() }?.let { t -> splitTitle(t).first } ?: "Серия ${e.number}"}",
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium, color = if (watched) K.muted else K.text,
        )
        Text(
            when {
                watched -> "просмотрена"
                sec > 0 -> "осталось ${formatMinutes((e.duration - sec).coerceAtLeast(0))}"
                else -> formatMinutes(e.duration)
            },
            style = MaterialTheme.typography.labelMedium, color = K.muted, maxLines = 1,
        )
    }
}

/** ~4½ stills across a 1080p screen (960 dp minus the side insets). */
private val EPISODE_W = 180.dp

private fun isFullyWatched(item: Item): Boolean =
    if (item.seasons.isNotEmpty()) item.seasons.all { s -> s.episodes.all { it.watching?.status == 1 } }
    else item.videos.isNotEmpty() && item.videos.all { it.watching?.status == 1 }

/** Same rule as Home: first unfinished episode at/after the last touched one. */
private fun resumeTarget(item: Item): ResumeTarget? {
    if (item.seasons.isNotEmpty()) {
        val flat = item.seasons.sortedBy { it.number }.flatMap { s -> s.episodes.sortedBy { it.number }.map { s.number to it } }
        val last = flat.indexOfLast { (_, e) -> e.watching?.status == 1 || resumeSec(e) > 0 }
        val next = flat.drop(maxOf(last, 0)).firstOrNull { (_, e) -> e.watching?.status != 1 } ?: return null
        val (s, e) = next
        return ResumeTarget(item.id, s, e.number, resumeSec(e))
    }
    val v = item.videos.firstOrNull { resumeSec(it) > 0 || it.watching?.status == 0 } ?: return null
    return ResumeTarget(item.id, null, v.number, resumeSec(v))
}

/** Full description: kino.pub's Russian text, IMDb's English one, then every voiceover. Back closes. */
@Composable
private fun PlotDialog(title: String, ru: String?, en: String?, audio: List<String>, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val scroll = androidx.compose.foundation.rememberScrollState()
        val scope = rememberCoroutineScope()
        Column(
            Modifier
                .width(900.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(K.surface)
                .padding(28.dp)
                .focusRequester(focus)
                .focusable()
                // ↑ ↓ scroll long texts; OK or Back closes.
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionDown -> { scope.launch { scroll.animateScrollBy(160f) }; true }
                        Key.DirectionUp -> { scope.launch { scroll.animateScrollBy(-160f) }; true }
                        Key.DirectionCenter, Key.Enter -> { onDismiss(); true }
                        else -> false
                    }
                }
                .verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = K.text)
            ru?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = K.text) }
            en?.let { Text("IMDb · $it", style = MaterialTheme.typography.bodyMedium, color = K.muted) }
            if (audio.isNotEmpty()) Text("Озвучка: " + audio.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = K.text)
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
