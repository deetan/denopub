package dev.dt.kinopub.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import dev.dt.kinopub.ui.common.splitTitle
import dev.dt.kinopub.ui.common.plural
import dev.dt.kinopub.ui.common.ActionMenu
import dev.dt.kinopub.ui.common.MenuAction
import androidx.compose.ui.input.key.Key
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.tv.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.dt.kinopub.AppContainer
import dev.dt.kinopub.data.ContinueEntry
import dev.dt.kinopub.data.ResumeTarget
import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.ui.common.Badge
import dev.dt.kinopub.ui.common.ContinueCard
import dev.dt.kinopub.ui.common.PosterCard
import dev.dt.kinopub.ui.common.ProgressLine
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import dev.dt.kinopub.ui.common.formatMinutes
import dev.dt.kinopub.ui.theme.K

/**
 * Home = three jobs, top to bottom, in order of how often they happen:
 *  1. Continue what I'm watching (first card focused on launch: OK = play).
 *  2. Wishlist, with "new" markers for things added from the phone since last look.
 *  3. What's new on kinopub.
 */
@Composable
fun HomeScreen(
    c: AppContainer,
    onPlay: (ResumeTarget) -> Unit,
    onOpen: (Long) -> Unit,
    onSearch: () -> Unit,
    onLive: (url: String, title: String) -> Unit,
) {
    val vm: HomeViewModel = viewModel(factory = viewModelFactory { initializer { HomeViewModel(c.repository, c.watchNext) } })
    remember { vm.refresh() } // once per visit, before the first read of state
    val state by vm.state.collectAsState()
    val sport by c.sport.state.collectAsState()
    val recs by c.recs.state.collectAsState()
    val recPicks = remember(recs.rows, recs.rowShuffle) { recs.shown() }
    // Filtered after the shuffle, so a title just marked watched leaves without moving the others.
    val recRows = remember(recPicks, state.gone) {
        recPicks.map { (row, picks) -> row to picks.filter { it.item.id !in state.gone } }.filter { it.second.isNotEmpty() }
    }
    // Channels, guide and still frames refresh only while Home is on screen (never during playback).
    // Only while the app is actually visible: Home stays composed when the app is in the
    // background (TV off), and the loop used to keep fetching frames there.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    // Back in the foreground (TV switched on, app reopened): reload Home. The first start is
    // already covered by the refresh above.
    LaunchedEffect(Unit) {
        var first = true
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            if (!first) vm.refresh()
            first = false
            c.recs.ensure() // no-op unless the rows are missing or older than 12 h
        }
    }
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { c.sport.run() } }
    // Focused sport card plays its channel live, muted, after a short dwell (not while flying by).
    val preview = rememberLivePreview(c.http)
    var focusedSport by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(focusedSport) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            try {
                val ch = sport.channels.firstOrNull { it.name == focusedSport } ?: return@repeatOnLifecycle
                kotlinx.coroutines.delay(700)
                preview.show(ch.name, ch.stream)
                kotlinx.coroutines.awaitCancellation()
            } finally {
                preview.show(null, null)
            }
        }
    }
    var minute by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); minute = System.currentTimeMillis() } }

    val firstFocus = remember { FocusRequester() }
    val continueRow = rememberLazyListState()
    val column = rememberLazyListState()
    suspend fun focusTop() {
        column.scrollToItem(0)
        continueRow.scrollToItem(0)
        repeat(20) { if (runCatching { firstFocus.requestFocus() }.isSuccess) return; kotlinx.coroutines.delay(50) }
    }
    var focusedOnce by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<Pair<String, List<MenuAction>>?>(null) }
    val data = state.shown

    menu?.let { (title, actions) -> ActionMenu(title, actions) { menu = null } }
    // Marking a whole title watched always offers an IMDb rating; if he rated it before, the dialog
    // shows that rating (Back keeps it).
    var ratePrompt by remember { mutableStateOf<dev.dt.kinopub.ui.player.RatePrompt?>(null) }
    val rateScope = rememberCoroutineScope()
    ratePrompt?.let { p -> dev.dt.kinopub.ui.common.RateDialog(c, p.imdbId, splitTitle(p.title).first, p.current) { ratePrompt = null } }
    // Coming back from a title card / search / player: return focus to the card you left from — or to
    // its neighbour, if it was marked watched there. Rows keep their scroll position (saveable lazy
    // states), so that card is on screen.
    fun neighbour(gone: Set<Long>): String? {
        val d = state.data ?: return vm.lastFocusKey
        val rows = listOf(d.continueSerials, d.continueMovies, d.continueKids).map { r -> r.map { "c:${it.itemId}" to it.itemId } } +
            listOf(d.wishlist.map { "w:${it.item.id}" to it.item.id }) +
            d.lists.map { l -> l.items.map { "list:${l.id}:${it.id}" to it.id } } +
            recPicks.map { (row, picks) -> picks.map { "r:${row.key}:${it.item.id}" to it.item.id } } +
            listOf(state.copy(gone = emptySet()).goodShown.map { "Лучшее за 2 года:${it.id}" to it.id })
        // Folder rows keep watched titles, so there the card itself is still a valid target.
        val stays = vm.lastFocusKey?.let { it.startsWith("w:") || it.startsWith("list:") } == true
        return if (stays) vm.lastFocusKey else dev.dt.kinopub.data.cardAfterRemoval(rows, vm.lastFocusKey, gone) ?: vm.lastFocusKey
    }
    val restoreFocus = remember { FocusRequester() }
    var restoreKey by remember { mutableStateOf(neighbour(state.gone)) }

    /** Focus moves to the neighbour first, then the card leaves: a vanishing focused card strands the remote. */
    fun watchedThenRate(id: Long) {
        val target = neighbour(state.gone + id)
        rateScope.launch {
            if (target != null && target != vm.lastFocusKey) {
                restoreKey = target
                for (i in 1..10) {
                    kotlinx.coroutines.delay(20)
                    if (runCatching { restoreFocus.requestFocus() }.isSuccess && vm.lastFocusKey == target) break
                }
                // The neighbour is in a row off screen: the top of Home is.
                if (vm.lastFocusKey != target) focusTop()
            }
            vm.markItemWatched(id) { item ->
                val imdb = item.imdb ?: return@markItemWatched
                rateScope.launch {
                    ratePrompt = dev.dt.kinopub.ui.player.RatePrompt(imdb, item.title, c.rater.myRating(dev.dt.kinopub.data.api.ImdbRater.tconst(imdb)))
                }
            }
        }
    }

    /** «Списки…»: every kino.pub folder, ✓ where the title is; OK toggles that folder (the site's dropdown). */
    fun listsMenu(id: Long, title: String) = vm.lists(id) { ls ->
        menu = "Списки · $title" to ls.map { l ->
            MenuAction(
                (if (l.inIt) "✓  " else "+  ") + l.title,
                if (l.inIt) "OK — убрать из этого списка" else "OK — добавить в этот список",
            ) { vm.setInList(id, l.id, l.title, !l.inIt) }
        }
    }

    /** [list] = the other-folder row this card sits in: adds «Убрать из «X»». */
    fun itemMenu(id: Long, title: String, inWishlist: Boolean, list: dev.dt.kinopub.data.BookmarkList? = null) {
        menu = title to listOfNotNull(
            MenuAction("Открыть карточку") { onOpen(id) },
            list?.let { l -> MenuAction("Убрать из «${l.title}»") { vm.removeFromList(id, l.id, l.title) } },
            if (inWishlist) MenuAction("Убрать из вишлиста") { vm.setWishlisted(id, false) }
            else MenuAction("Добавить в вишлист") { vm.setWishlisted(id, true) },
            MenuAction("Списки…") { listsMenu(id, title) },
            MenuAction("Начал смотреть", "добавить в «Продолжить»") { vm.setWatching(id) },
            MenuAction("Отметить просмотренным") { watchedThenRate(id) },
        )
    }

    /** «Лучшее за 2 года»: the usual item menu plus «Убрать из списка» (local, for good) / «Вернуть». */
    fun goodMenu(item: Item) {
        val name = splitTitle(item.title).first
        val hidden = item.id in state.goodHidden
        menu = name to listOfNotNull(
            MenuAction("Открыть карточку") { onOpen(item.id) },
            if (hidden) MenuAction("Вернуть в список") { vm.setGoodHidden(item.id, false) }
            else MenuAction("Убрать из списка", "больше не показывать здесь") { vm.setGoodHidden(item.id, true) },
            MenuAction("Добавить в вишлист") { vm.setWishlisted(item.id, true) },
            MenuAction("Списки…") { listsMenu(item.id, name) },
            MenuAction("Начал смотреть", "добавить в «Продолжить»") { vm.setWatching(item.id) },
            MenuAction("Отметить просмотренным") { watchedThenRate(item.id) },
        )
    }

    /**
     * [my] = his IMDb rating once read ([known]); the menu opens at once and the rating line fills
     * in when IMDb answers. Recommendations include films he saw elsewhere and never rated.
     */
    fun recMenu(item: Item, my: Int? = null, known: Boolean = false) {
        val removed = item.id in recs.dismissed
        val name = splitTitle(item.title).first
        menu = name to listOfNotNull(
            MenuAction("Открыть карточку") { onOpen(item.id) },
            item.imdb?.let { imdb ->
                MenuAction(
                    if (my != null) "Моя оценка IMDb ★ $my" else "Оценить на IMDb",
                    when { !known -> "проверяю оценку…"; my != null -> "изменить"; else -> "уже смотрел — оценить" },
                ) { ratePrompt = dev.dt.kinopub.ui.player.RatePrompt(imdb, item.title, my) }
            },
            if (removed) MenuAction("Вернуть в рекомендации") { c.recs.dismiss(item, on = false) }
            else MenuAction("Убрать из рекомендаций", "не моё — учесть в подборе") { c.recs.dismiss(item) },
            MenuAction("Добавить в вишлист") { vm.setWishlisted(item.id, true) },
            MenuAction("Списки…") { listsMenu(item.id, name) },
            MenuAction("Начал смотреть", "добавить в «Продолжить»") { vm.setWatching(item.id) },
            MenuAction("Отметить просмотренным") { watchedThenRate(item.id) },
        )
        val imdb = item.imdb
        if (!known && imdb != null) rateScope.launch {
            val r = c.rater.myRating(dev.dt.kinopub.data.api.ImdbRater.tconst(imdb))
            if (menu?.first == name) recMenu(item, r, known = true)
        }
    }

    fun continueMenu(e: ContinueEntry) {
        menu = splitTitle(e.title).first to listOfNotNull(
            MenuAction("Открыть карточку") { onOpen(e.itemId) },
            e.episodeLabel?.let { ep ->
                MenuAction("Отметить $ep просмотренной", "продолжить со следующей") {
                    vm.setEpisodeWatched(e.itemId, e.target.season, e.target.episode)
                }
            },
            MenuAction(if (e.isSerial) "Отметить весь сериал просмотренным" else "Отметить просмотренным") {
                watchedThenRate(e.itemId)
            },
            MenuAction("Убрать из «Продолжить»", "очистить историю на kino.watch") { vm.removeFromContinue(e.itemId) },
            MenuAction("Добавить в вишлист") { vm.setWishlisted(e.itemId, true) },
            MenuAction("Списки…") { listsMenu(e.itemId, splitTitle(e.title).first) },
        )
    }

    LaunchedEffect(data != null, state.error) {
        if (data != null || state.error != null) c.uiReady.value = true
    }

    if (data == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                state.error?.let { "Не загрузилось: $it" } ?: "Загрузка…",
                color = if (state.error != null) K.badge else K.muted,
            )
        }
        return
    }

    // Focus the first card as soon as anything is on screen (cached data), and again when the
    // fresh load lands — unless the user has already started moving around.
    var userMoved by remember { mutableStateOf(false) }
    val track: Modifier.(String) -> Modifier = { key ->
        this.onFocusChanged { if (it.isFocused) vm.lastFocusKey = key }
            .then(if (key == restoreKey) Modifier.focusRequester(restoreFocus) else Modifier)
    }
    LaunchedEffect(state.loading, data != null) {
        if (data == null || (focusedOnce && (userMoved || state.loading))) return@LaunchedEffect
        if (!focusedOnce && restoreKey != null) {
            repeat(20) {
                if (runCatching { restoreFocus.requestFocus() }.isSuccess) {
                    focusedOnce = true; userMoved = true; return@LaunchedEffect
                }
                kotlinx.coroutines.delay(50)
            }
        }
        column.scrollToItem(0)
        continueRow.scrollToItem(0)
        repeat(20) {
            if (runCatching { firstFocus.requestFocus() }.isSuccess) { focusedOnce = true; return@LaunchedEffect }
            kotlinx.coroutines.delay(50)
        }
    }

    // Back on Home: first go to the first "continue" card; there, a second Back within 2.5 s exits.
    val firstKey = (data.continueSerials + data.continueMovies + data.continueKids).firstOrNull()?.let { "c:${it.itemId}" }
        ?: data.wishlist.firstOrNull()?.let { "w:${it.item.id}" }
    var exitArmed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as? android.app.Activity
    LaunchedEffect(exitArmed) { if (exitArmed) { kotlinx.coroutines.delay(2_500); exitArmed = false } }
    BackHandler {
        when {
            firstKey != null && vm.lastFocusKey != firstKey -> scope.launch {
                exitArmed = false
                column.animateScrollToItem(0)
                continueRow.scrollToItem(0)
                runCatching { firstFocus.requestFocus() }
            }
            exitArmed -> activity?.finish()
            else -> exitArmed = true
        }
    }

    // The focused Continue title's art fills the screen behind everything (set by the Continue
    // row, see ContinueHero); the switch waits out a short dwell so flying past cards loads nothing.
    var backdropWanted by remember { mutableStateOf(data.continueWatching.firstOrNull()?.poster) }
    var backdrop by remember { mutableStateOf(backdropWanted) }
    // Left edge of the top bar (update button, «Поиск», «Картины»), so the hero's right column ends
    // before it instead of running under a wider «Обновить до X.Y.Z».
    var topBarLeft by remember { mutableStateOf(Dp.Unspecified) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val backdropCtx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(backdropWanted) {
        kotlinx.coroutines.delay(BACKDROP_DWELL_MS)
        // Decode first, so the crossfade never fades the old art out into an empty (dark) frame.
        backdropWanted?.let { coil3.SingletonImageLoader.get(backdropCtx).execute(backdropRequest(backdropCtx, it)) }
        backdrop = backdropWanted
    }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) userMoved = true
            if (it.type == KeyEventType.KeyDown && it.key == Key.Search) { onSearch(); true } else false
        },
    ) {
    HomeBackdrop(if (data.continueWatching.isNotEmpty()) backdrop else null)
    LazyColumn(
        Modifier.fillMaxSize(),
        state = column,
        contentPadding = PaddingValues(bottom = K.screenPadV),
        verticalArrangement = Arrangement.spacedBy(K.rowGap),
    ) {
        if (data.continueWatching.isNotEmpty()) item("continue") {
            // "Continue" owns the top of the screen: a hero describing the focused title, then
            // two compact rows — grown-up titles first, kids' (cartoons) second, so a child can
            // find theirs without wading through the rest.
            var focused by remember { mutableStateOf(data.continueWatching.first()) }
            LaunchedEffect(focused.poster) { backdropWanted = focused.poster }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // The focused title may have just left the row (marked watched).
                ContinueHero(if (data.continueWatching.any { it.itemId == focused.itemId }) focused else data.continueWatching.first(), topBarLeft)
                @Composable
                fun card(e: ContinueEntry, first: Boolean) = ContinueCard(
                    title = splitTitle(e.title).first,
                    image = e.poster,
                    episodeLabel = e.episodeLabel,
                    meta = continueMeta(e),
                    progress = e.progress,
                    newBadge = e.newEpisodes.takeIf { it > 0 }?.let { "+$it" },
                    onClick = { onPlay(e.target) },
                    onLongClick = { continueMenu(e) },
                    width = 160.dp,
                    modifier = Modifier
                        .onFocusChanged { if (it.isFocused) focused = e }
                        .track("c:${e.itemId}")
                        .then(if (first) Modifier.focusRequester(firstFocus) else Modifier),
                )

                // Three rows, each newest first (last watched or "Начал смотреть"):
                // serials, movies, kids. The first card of the first non-empty row gets focus.
                val rows = listOf(
                    "Сериалы" to data.continueSerials,
                    "Фильмы" to data.continueMovies,
                    "Детям" to data.continueKids,
                ).filter { it.second.isNotEmpty() }
                rows.forEachIndexed { r, (label, entries) ->
                    Text(
                        label, style = MaterialTheme.typography.labelMedium, color = K.muted,
                        modifier = Modifier.padding(horizontal = K.screenPadH, vertical = 0.dp),
                    )
                    LazyRow(
                        state = if (r == 0) continueRow else rememberLazyListState(),
                        contentPadding = PaddingValues(horizontal = K.screenPadH),
                        horizontalArrangement = Arrangement.spacedBy(K.cardGap),
                    ) {
                        itemsIndexed(entries, key = { _, e -> e.itemId }) { i, e -> card(e, first = r == 0 && i == 0) }
                    }
                }
            }
        }

        if (sport.channels.isNotEmpty()) item("sport") {
            Section("Спорт", action = { RefreshButton(sport.refreshing) { scope.launch { c.sport.refresh() } } }) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = K.screenPadH),
                    horizontalArrangement = Arrangement.spacedBy(K.cardGap),
                ) {
                    items(sport.channels, key = { it.name }) { ch ->
                        val now = sport.now(ch, minute)
                        val progress = now?.let { ((minute - it.start).toFloat() / (it.stop - it.start)).coerceIn(0f, 1f) } ?: 0f
                        dev.dt.kinopub.ui.common.SportCard(
                            channel = ch.title,
                            // Only a recent frame; a stale one would show what was on hours ago.
                            image = sport.snaps[ch.name]?.takeIf { minute - java.io.File(it).lastModified() < 15 * 60_000 }
                                ?.let { "file://$it" } ?: ch.logo,
                            programme = now?.title,
                            until = now?.let { hhmm(it.stop) },
                            progress = progress,
                            onClick = { onLive(ch.stream, ch.title) },
                            live = if (preview.playing == ch.name) { { LivePreviewSurface(preview) } } else null,
                            modifier = Modifier
                                .onFocusChanged {
                                    if (it.isFocused) focusedSport = ch.name
                                    else if (focusedSport == ch.name) focusedSport = null
                                }
                                .track("s:${ch.name}"),
                        )
                    }
                }
            }
        }

        if (data.wishlist.isNotEmpty()) item("wishlist") {
            Section("Вишлист", badge = data.newInWishlist.takeIf { it > 0 }?.let { "$it ${plural(it, "новое", "новых", "новых")}" }) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = K.screenPadH),
                    horizontalArrangement = Arrangement.spacedBy(K.cardGap),
                ) {
                    items(data.wishlist, key = { it.item.id }) { w ->
                        PosterCard(
                            title = splitTitle(w.item.title).first,
                            image = w.item.posters?.medium,
                            subtitle = w.item.year?.toString(),
                            badge = if (w.isNew) "НОВОЕ" else null,
                            serial = w.item.isSerial,
                            onClick = { onOpen(w.item.id) },
                            onLongClick = { itemMenu(w.item.id, splitTitle(w.item.title).first, inWishlist = true) },
                            modifier = Modifier
                                .onFocusChanged { if (it.isFocused) vm.onWishlistFocus(w.item.id) else vm.onWishlistBlur(w.item.id) }
                                .track("w:${w.item.id}")
                                .then(if (data.continueWatching.isEmpty() && w == data.wishlist.first()) Modifier.focusRequester(firstFocus) else Modifier),
                        )
                    }
                }
            }
        }

        val onMenu: (Item) -> Unit = { itemMenu(it.id, splitTitle(it.title).first, inWishlist = false) }
        // The account's other bookmark folders (a kid's list…), one row each, right after the wishlist.
        // Keyed by folder id: two folders may share a title, or be named like a built-in row.
        data.lists.forEach { l ->
            posterRow(
                l.title, l.items, onOpen, { itemMenu(it.id, splitTitle(it.title).first, inWishlist = false, list = l) }, track,
                key = "list:${l.id}", subtitle = { it.year?.toString() },
            )
        }
        // Personal recommendations: pools rebuilt every 12 h, a weighted shuffle shown (new each
        // day and on ↻). The reason ("Christopher Nolan", "как «Жизнь Пи»") is the card's caption.
        recRows.forEachIndexed { i, (row, picks) ->
            item("rec:${row.key}") {
                // The last card of every row is «Другие» (↻): other titles for that row only. After
                // it the row starts from its first card again, and focus moves there.
                val rowState = rememberLazyListState()
                val firstCard = remember { FocusRequester() }
                var focusFirst by remember { mutableStateOf(false) }
                LaunchedEffect(picks.firstOrNull()?.item?.id) {
                    rowState.scrollToItem(0)
                    if (!focusFirst) return@LaunchedEffect
                    focusFirst = false
                    // The first card composes a frame after the scroll; retry briefly.
                    repeat(20) { if (runCatching { firstCard.requestFocus() }.isSuccess) return@LaunchedEffect; kotlinx.coroutines.delay(50) }
                }
                Section(row.title) {
                    LazyRow(
                        state = rowState,
                        contentPadding = PaddingValues(horizontal = K.screenPadH),
                        horizontalArrangement = Arrangement.spacedBy(K.cardGap),
                    ) {
                        itemsIndexed(picks, key = { _, r -> r.item.id }) { idx, r ->
                            PosterCard(
                                title = splitTitle(r.item.title).first,
                                image = r.item.posters?.medium,
                                subtitle = if (row.key == "fresh") freshSubtitle(r) else r.reason,
                                // Stays in place after «Убрать» (a vanishing focused card strands the
                                // remote); gone on the next shuffle / Home visit.
                                badge = if (r.item.id in recs.dismissed) "УБРАНО" else null,
                                onClick = { onOpen(r.item.id) },
                                onLongClick = { recMenu(r.item) },
                                modifier = Modifier.track("r:${row.key}:${r.item.id}")
                                    .then(if (idx == 0) Modifier.focusRequester(firstCard) else Modifier),
                            )
                        }
                        item(key = "more") {
                            dev.dt.kinopub.ui.common.MoreCard(busy = recs.building && i == 0) {
                                focusFirst = true
                                c.recs.refreshRow(row.key)
                            }
                        }
                    }
                }
            }
        }
        posterRow("Новые фильмы", data.freshMovies, onOpen, onMenu, track)
        posterRow("Новые сериалы", data.freshSerials, onOpen, onMenu, track)
        posterRow("Популярное", data.hot, onOpen, onMenu, track)
        // «Лучшее за 2 года»: the whole pool, shown a rec row's count at a time; ↻ at the end brings
        // the next batch (wrapping) and focus moves to its first card, as in the rec rows.
        val good = state.goodShown
        if (good.isNotEmpty()) item("Лучшее за 2 года") {
            val rowState = rememberLazyListState()
            val firstCard = remember { FocusRequester() }
            var focusFirst by remember { mutableStateOf(false) }
            LaunchedEffect(state.goodBatch) {
                if (!focusFirst) return@LaunchedEffect
                rowState.scrollToItem(0)
                focusFirst = false
                repeat(20) { if (runCatching { firstCard.requestFocus() }.isSuccess) return@LaunchedEffect; kotlinx.coroutines.delay(50) }
            }
            Section("Лучшее за 2 года", hint = "Просмотренные не показываются · долгое нажатие — убрать из списка") {
                LazyRow(
                    state = rowState,
                    contentPadding = PaddingValues(horizontal = K.screenPadH),
                    horizontalArrangement = Arrangement.spacedBy(K.cardGap),
                ) {
                    itemsIndexed(good, key = { _, it -> it.id }) { idx, it ->
                        PosterCard(
                            title = splitTitle(it.title).first,
                            image = it.posters?.medium,
                            subtitle = listOfNotNull(it.year?.toString(), it.imdbRating?.let { r -> "IMDb %.1f".format(r) }).joinToString(" · "),
                            badge = if (it.id in state.goodHidden) "УБРАНО" else null,
                            onClick = { onOpen(it.id) },
                            onLongClick = { goodMenu(it) },
                            modifier = Modifier.track("Лучшее за 2 года:${it.id}")
                                .then(if (idx == 0) Modifier.focusRequester(firstCard) else Modifier),
                        )
                    }
                    if (state.goodHasMore) item(key = "more") {
                        dev.dt.kinopub.ui.common.MoreCard(busy = false) {
                            focusFirst = true
                            vm.nextGoodBatch()
                        }
                    }
                }
            }
        }
    }
        // Always-visible top bar, top-right: update button (ui/home/UpdateButton.kt), «Поиск»,
        // «Картины»; ↑ from the first row reaches it.
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = K.screenPadV, end = K.screenPadH)
                .onGloballyPositioned { c -> topBarLeft = with(density) { c.boundsInRoot().left.toDp() } },
            horizontalArrangement = Arrangement.spacedBy(K.cardGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        // The buttons float over the hero with no focusable neighbours below, so the default
        // focus search can get stuck here. ↓ always goes back to the first card.
        val backToCards = Modifier.onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown)
                runCatching { firstFocus.requestFocus() }.isSuccess else false
        }
        // The one update button (⟳, or «Обновить до X.Y.Z» once a release is known), leftmost:
        // ← from it goes back to the cards (nothing focusable to its left).
        UpdateButton(
            c.updater, vm::flash,
            backToCards.onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft)
                    runCatching { firstFocus.requestFocus() }.isSuccess else false
            },
        )
        // The one place to find anything, by title or by asking Claude: bigger and filled (owner, 2026-12-26).
        androidx.tv.material3.Button(
            onClick = onSearch, modifier = backToCards.height(48.dp),
            colors = androidx.tv.material3.ButtonDefaults.colors(
                containerColor = K.surfaceHi, contentColor = K.text, focusedContainerColor = K.accent, focusedContentColor = K.onAccent,
            ),
        ) {
            androidx.tv.material3.Icon(androidx.compose.ui.res.painterResource(dev.dt.kinopub.R.drawable.ic_search), null, Modifier.size(22.dp))
            Text("Поиск", style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
        }
        // The paintings show (same as the screensaver, ui/art/ArtShow.kt) on demand.
        val ctx = androidx.compose.ui.platform.LocalContext.current
        OutlinedButton(
            onClick = { ctx.startActivity(android.content.Intent(ctx, dev.dt.kinopub.ui.art.ArtActivity::class.java)) },
            modifier = backToCards,
        ) { Text("Картины") }
        }
        if (exitArmed) {
            Text(
                "Нажмите «Назад» ещё раз, чтобы выйти", color = K.text, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp)
                    .background(K.surfaceHi, androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        state.message?.let {
            Text(
                it, color = K.text, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                    .background(K.surfaceHi, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.posterRow(
    title: String, items: List<Item>, onOpen: (Long) -> Unit, onMenu: (Item) -> Unit,
    track: Modifier.(String) -> Modifier,
    key: String = title,
    subtitle: (Item) -> String? = { listOfNotNull(it.year?.toString(), it.imdbRating?.let { r -> "IMDb %.1f".format(r) }).joinToString(" · ") },
) {
    if (items.isEmpty()) return
    item(key) {
        Section(title) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = K.screenPadH),
                horizontalArrangement = Arrangement.spacedBy(K.cardGap),
            ) {
                items(items, key = { it.id }) { it ->
                    PosterCard(
                        title = splitTitle(it.title).first,
                        image = it.posters?.medium,
                        subtitle = subtitle(it),
                        onClick = { onOpen(it.id) },
                        onLongClick = { onMenu(it) },
                        serial = it.isSerial,
                        modifier = Modifier.track("$key:${it.id}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun Section(
    title: String,
    badge: String? = null,
    action: (@Composable () -> Unit)? = null,
    hint: String? = null, // one muted line under the title
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            Row(
                Modifier.padding(horizontal = K.screenPadH),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = K.text)
                badge?.let { Badge(it) }
                action?.invoke()
            }
            hint?.let {
                Text(
                    it, style = MaterialTheme.typography.labelSmall, color = K.muted, maxLines = 1,
                    modifier = Modifier.padding(horizontal = K.screenPadH).padding(top = 2.dp),
                )
            }
        }
        content()
    }
}

/** Small round "↻" by a row title; spins while [busy]. */
@Composable
private fun RefreshButton(busy: Boolean, onClick: () -> Unit) {
    val spin = androidx.compose.animation.core.rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(
        0f, 360f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)),
        label = "angle",
    )
    androidx.tv.material3.Surface(
        onClick = { if (!busy) onClick() },
        colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = K.surfaceHi,
        ),
        shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(androidx.compose.foundation.shape.CircleShape),
        modifier = Modifier.size(36.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "↻", style = MaterialTheme.typography.titleLarge, color = if (busy) K.text else K.muted,
                modifier = Modifier.graphicsLayer { rotationZ = if (busy) angle else 0f },
            )
        }
    }
}

private fun continueMeta(e: ContinueEntry): String {
    val left = (e.durationSec - e.target.startSec).coerceAtLeast(0)
    return when {
        e.target.startSec > 0 -> "ещё ${formatMinutes(left)}"
        e.isSerial -> "след. серия"
        else -> "сначала"
    }
}

/** Big description of the focused "continue" card: answers "what was this, where am I". */
@Composable
private fun ContinueHero(e: ContinueEntry, topBarLeft: Dp = Dp.Unspecified) {
    // Its right column starts at screenPadH + 420 + 32 dp and must end 16 dp before the top bar.
    val infoMax = if (topBarLeft == Dp.Unspecified) Dp.Unspecified else maxOf(120.dp, topBarLeft - K.screenPadH - 420.dp - 32.dp - 16.dp)
    // Compact, two columns: what it is (left) · where you are (right). ~92dp tall so 3.5
    // Continue rows fit under it.
    // Its art is the full-screen [HomeBackdrop] behind it now (owner, 2026-12-12).
    Box(Modifier.fillMaxWidth().height(92.dp)) {
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = K.screenPadH, end = 200.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            val (ru, original) = splitTitle(e.title)
            Column(Modifier.width(420.dp)) {
                Text(ru, style = MaterialTheme.typography.headlineSmall, color = K.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                original?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = K.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Column(Modifier.widthIn(max = infoMax), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        listOfNotNull(e.episodeLabel, continueMeta(e)).joinToString("  ·  "),
                        style = MaterialTheme.typography.bodyMedium, color = K.text, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (e.newEpisodes > 0) Badge("+${e.newEpisodes} ${plural(e.newEpisodes, "новая", "новые", "новых")}")
                }
                if (e.isSerial && e.remainingEpisodes > 1) {
                    Text("ещё ${e.remainingEpisodes} ${plural(e.remainingEpisodes, "серия", "серии", "серий")} впереди", style = MaterialTheme.typography.labelMedium, color = K.muted)
                }
                ProgressLine(e.progress, Modifier.width(260.dp), height = 3.dp)
            }
        }
    }
}

private const val BACKDROP_DWELL_MS = 300L

/** Same request for the preload and the image, so the second is a memory-cache hit. */
private fun backdropRequest(ctx: android.content.Context, url: String) =
    coil3.request.ImageRequest.Builder(ctx).data(url).size(960, 540).build()

/**
 * Full-screen art behind all of Home: one image (crossfading on change), decoded at half 1080p —
 * it sits under a scrim, and a full-size bitmap per title is too much for the Chromecast. No blur.
 * Steep vertical fade: full art only at the very top edge, dim (~25 %) under the hero text and the
 * buttons, plain background from the first row of cards down.
 */
@Composable
private fun HomeBackdrop(url: String?) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.animation.Crossfade(url, animationSpec = androidx.compose.animation.core.tween(450), label = "backdrop") { u ->
        if (u != null) AsyncImage(
            remember(u) { backdropRequest(ctx, u) },
            null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
        )
    }
    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(
                // art visible: 100 % at the very top, ~45 % at 15 %, ~25 % under the header and
                // buttons, ~8 % at half height, none from the first row of cards (owner, 2026-12-12).
                0f to Color.Transparent, 0.15f to K.bg.copy(alpha = 0.55f), 0.3f to K.bg.copy(alpha = 0.75f),
                0.5f to K.bg.copy(alpha = 0.92f), 0.65f to K.bg,
            )),
    )
}

private fun hhmm(ms: Long): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

/**
 * «Новинки для вас» card line: year · IMDb rating · why. The reason is stored as "year · why"
 * (persisted rows), so the rating is spliced in at display time — cached rows show it at once.
 */
internal fun freshSubtitle(r: dev.dt.kinopub.data.RecItem): String? {
    val rating = r.item.imdbRating?.takeIf { it > 0 }?.let { "IMDb %.1f".format(it) } ?: return r.reason
    val year = r.item.year?.toString()
    val why = r.reason?.split(" · ")?.filterNot { it == year }?.joinToString(" · ")?.takeIf { it.isNotBlank() }
    return listOfNotNull(year, rating, why).joinToString(" · ")
}
