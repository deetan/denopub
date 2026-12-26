package dev.dt.kinopub.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.tv.material3.FilterChip
import androidx.tv.material3.FilterChipDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.dt.kinopub.AppContainer
import dev.dt.kinopub.data.api.Item
import dev.dt.kinopub.ui.common.PosterCard
import dev.dt.kinopub.ui.common.splitTitle
import dev.dt.kinopub.ui.theme.K

private val TYPES = listOf(null to "Всё", "movie" to "Фильмы", "serial" to "Сериалы")

/** One search. A key press cancels the running one, and that is not an error: show nothing for it. */
internal suspend fun runSearch(load: suspend () -> List<Item>, onResults: (List<Item>) -> Unit, onStatus: (String?) -> Unit) {
    onStatus("Ищу…")
    try {
        val items = load()
        onResults(items)
        onStatus(if (items.isEmpty()) "Ничего не нашлось" else null)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("denopub", "search: failed: ${e.message?.take(200)}")
        onStatus("Ошибка: ${e.message}")
    }
}

/**
 * The one search box ([SearchViewModel]): typed text searches kino.pub, a dictated phrase (hold 🎤) or
 * 🔍 on the keyboard goes to Claude. Its posters take the focus and the keyboard closes; ↑ goes back
 * to the box to refine. 🎤 works only while the box has the focus: elsewhere it is Google's Assistant.
 */
@Composable
fun SearchScreen(c: AppContainer, onOpen: (Long) -> Unit) {
    val vm: SearchViewModel = viewModel(factory = viewModelFactory {
        initializer {
            SearchViewModel(
                search = c.repository::search,
                ask = c.assistant::ask,
                find = { t -> c.recs.kinopubFor(t.tconst, t.original ?: t.title, t.year, t.title).also { c.recs.saveMapping() } },
                watching = { c.repository.cachedHome()?.continueWatching.orEmpty().map { e -> splitTitle(e.title).let { it.second ?: it.first } } },
            )
        }
    })
    val s by vm.state.collectAsState()
    val fieldFocus = remember { FocusRequester() }
    val cardFocus = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    var focusedCard by remember { mutableStateOf<Found?>(null) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Coming back from a card: its poster, not the box (which would open the keyboard over the posters).
    var target by remember { mutableStateOf(vm.lastOpened?.takeIf { id -> s.results.any { it.item.id == id } }) }
    var shownAnswers by remember { mutableIntStateOf(s.answers) }

    val open = { id: Long -> vm.lastOpened = id; onOpen(id) }

    LaunchedEffect(Unit) {
        if (target == null) runCatching { fieldFocus.requestFocus() }
        else { withFrameNanos { }; if (runCatching { cardFocus.requestFocus() }.isFailure) fieldFocus.requestFocus() }
    }
    LaunchedEffect(s.answers) {
        if (s.answers == shownAnswers) return@LaunchedEffect
        shownAnswers = s.answers
        target = s.results.firstOrNull()?.item?.id
        keyboard?.hide()
        repeat(2) { withFrameNanos { } } // the new posters must be laid out before one can take the focus
        runCatching { cardFocus.requestFocus() }
    }
    LaunchedEffect(s.thinking) { if (s.thinking) keyboard?.hide() }
    LaunchedEffect(s.open) { s.open?.let { vm.opened(); open(it) } }

    Column(
        Modifier.fillMaxSize().padding(horizontal = K.screenPadH, vertical = K.screenPadV),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicTextField(
                value = s.query,
                onValueChange = vm::onText,
                singleLine = true,
                textStyle = TextStyle(color = K.text, fontSize = 22.sp),
                cursorBrush = SolidColor(K.accent),
                // The TV has only English enabled; the hint makes Gboard open in Russian, with 🌐 for English.
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, hintLocales = LocaleList("ru-RU,en-US")),
                keyboardActions = KeyboardActions(onSearch = { vm.submit() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(fieldFocus)
                    // A text field swallows the D-pad; let ↓ / → leave it for the chips and results.
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                            Key.DirectionRight -> if (s.query.isEmpty()) focusManager.moveFocus(FocusDirection.Right) else false
                            else -> false
                        }
                    }
                    .onFocusChanged { fieldFocused = it.isFocused }
                    .background(K.surface, RoundedCornerShape(8.dp))
                    .border(2.dp, if (fieldFocused) K.accent else K.surfaceHi, RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                decorationBox = { inner ->
                    Box {
                        if (s.query.isEmpty()) Text(
                            if (s.reply != null) "Уточните: «а поновее?»" else "Название или «что посмотреть на Новый год»",
                            color = K.muted, fontSize = 22.sp, maxLines = 1,
                        )
                        inner()
                    }
                },
            )
            TYPES.forEach { (t, label) ->
                FilterChip(
                    selected = s.type == t,
                    onClick = { vm.setType(t) },
                    colors = FilterChipDefaults.colors(
                        selectedContainerColor = K.surfaceHi,
                        selectedContentColor = K.text,
                        focusedContainerColor = K.accent,
                        focusedContentColor = K.onAccent,
                        focusedSelectedContainerColor = K.accent,
                        focusedSelectedContentColor = K.onAccent,
                    ),
                ) { Text(label) }
            }
        }
        s.asked?.let { Text("Вы: $it", color = K.muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (s.thinking) Text("Думаю…", color = K.accent, style = MaterialTheme.typography.titleMedium)
        s.reply?.let { Text(it, color = K.text, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        s.status?.let { Text(it, color = K.muted, style = MaterialTheme.typography.bodyMedium) }
        // One line kept for the focused pick's reason, so the posters don't jump.
        if (s.results.any { it.reason != null }) Text(
            focusedCard?.takeIf { it in s.results }?.reason ?: "Уточнить: ↑ и удерживайте 🎤",
            color = K.muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(K.cardGap),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(s.results, key = { it.item.id }) { f ->
                val item = f.item
                PosterCard(
                    title = splitTitle(item.title).first,
                    image = item.posters?.medium,
                    subtitle = listOfNotNull(item.year?.toString(), f.imdb?.let { "IMDb %.1f".format(it) }).joinToString(" · "),
                    onClick = { open(item.id) },
                    serial = item.isSerial,
                    modifier = Modifier
                        .then(if (item.id == target) Modifier.focusRequester(cardFocus) else Modifier)
                        .onFocusChanged { if (it.hasFocus) focusedCard = f },
                )
            }
        }
    }
}
