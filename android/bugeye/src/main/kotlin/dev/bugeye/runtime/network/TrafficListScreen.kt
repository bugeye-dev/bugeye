package dev.bugeye.runtime.network

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.core.formatDuration
import dev.bugeye.runtime.export.ExportActions
import dev.bugeye.runtime.repeats.RepeatCallsContent
import dev.bugeye.runtime.repeats.findRepeatGroups
import dev.bugeye.runtime.storage.WipeDataDialog
import dev.bugeye.runtime.theme.ArrivalRow
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeMotion
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeSpace
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.ButtonStyle
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.Chip
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.FilterChips
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.Link
import dev.bugeye.runtime.theme.ListCard
import dev.bugeye.runtime.theme.ListRow
import dev.bugeye.runtime.theme.MenuItem
import dev.bugeye.runtime.theme.NewRowsPill
import dev.bugeye.runtime.theme.NewRowsTracker
import dev.bugeye.runtime.theme.OverflowMenu
import dev.bugeye.runtime.theme.Screen
import dev.bugeye.runtime.theme.StatusTile
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.TopBar
import dev.bugeye.runtime.theme.TopBarAction
import dev.bugeye.runtime.theme.collectCoalesced
import dev.bugeye.runtime.theme.rememberArrivals
import dev.bugeye.runtime.theme.rememberAtTop
import dev.bugeye.runtime.theme.rememberReducedMotion
import java.util.Date
import kotlinx.coroutines.launch

private const val LIST_PAGE_SIZE = 40

/** A call at or past this many milliseconds counts as slow, the 1 s line from the design. */
internal const val SLOW_MILLIS = 1_000L

internal enum class CallFilter { ALL, FAILED, SLOW, MOCKED }

internal fun HttpExchange.isSlow(): Boolean = durationMillis >= SLOW_MILLIS

internal fun HttpExchange.matches(filter: CallFilter): Boolean = when (filter) {
    CallFilter.ALL -> true
    CallFilter.FAILED -> isFailure
    CallFilter.SLOW -> isSlow()
    CallFilter.MOCKED -> isMocked
}

@Composable
internal fun TrafficListScreen(onBack: () -> Unit, onSelect: (Long) -> Unit) {
    val store = BugeyeHub.instance?.traffic
    if (store == null) {
        Screen(title = "Network", onBack = onBack) {
            EmptyState(Symbol.Error, "Bugeye not running", "The controller did not register.", tone = ToneKind.Danger)
        }
        return
    }

    val exchanges by store.exchanges.collectCoalesced()
    var showRepeats by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showRepeats) { showRepeats = false }

    if (showRepeats) {
        Screen(title = "Repeats", subtitle = "Same call, more than once", onBack = { showRepeats = false }) {
            RepeatCallsContent(exchanges = exchanges, onSelect = onSelect)
        }
    } else {
        TrafficContent(
            exchanges = exchanges,
            store = store,
            onBack = onBack,
            onSelect = onSelect,
            onShowRepeats = { showRepeats = true },
        )
    }
}

@Composable
internal fun TrafficContent(
    exchanges: List<HttpExchange>,
    store: TrafficLog,
    onBack: () -> Unit,
    onSelect: (Long) -> Unit,
    onShowRepeats: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(CallFilter.ALL) }
    var visibleCount by remember { mutableIntStateOf(LIST_PAGE_SIZE) }
    var confirmClear by remember { mutableStateOf(false) }
    var exportError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = BugeyeTheme.colors

    val searched = remember(exchanges, query) { exchanges.filter { it.matchesQuery(query) } }
    val filtered = remember(searched, filter) { searched.filter { it.matches(filter) } }
    val shown = remember(filtered, visibleCount) { filtered.take(visibleCount) }
    val repeatGroups = remember(exchanges) { exchanges.findRepeatGroups() }
    val listState = rememberLazyListState()
    val arrivals = rememberArrivals(exchanges.map { it.id })
    val atTop by rememberAtTop(listState)
    val tracker = remember(filter, query) { NewRowsTracker(filtered.map { it.id }) }
    val newCount = tracker.count(filtered.map { it.id }, atTop)
    fun export(calls: List<HttpExchange>) {
        exportError = null
        scope.launch { exportError = ExportActions.shareHar(context, calls) }
    }

    BackHandler(enabled = searching) {
        searching = false
        query = ""
    }
    if (confirmClear) {
        WipeDataDialog(
            title = "Clear captured calls?",
            text = "Discards all ${counted(exchanges.size, "call")} in the buffer. Mock rules are kept.",
            onConfirm = {
                store.clear()
                visibleCount = LIST_PAGE_SIZE
            },
            onDismiss = { confirmClear = false },
        )
    }

    val narrowed = filtered.size != exchanges.size
    val menu = buildList {
        if (narrowed && filtered.isNotEmpty()) {
            add(MenuItem("Export ${counted(filtered.size, "filtered call")}", { export(filtered) }, Symbol.Upload))
        }
        add(
            MenuItem(if (narrowed) "Export all ${exchanges.size}" else "Export HAR", {
                export(exchanges)
            }, Symbol.Upload, enabled = exchanges.isNotEmpty()),
        )
        add(MenuItem("Repeats", onShowRepeats, Symbol.Repeat))
        add(
            MenuItem("Clear", {
                confirmClear = true
            }, Symbol.Delete, destructive = true, enabled = exchanges.isNotEmpty()),
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(colors.canvas)) {
        SearchTopBar(
            title = "Network",
            subtitle = counted(exchanges.size, "call"),
            searching = searching,
            query = query,
            onQueryChange = {
                query = it
                visibleCount = LIST_PAGE_SIZE
            },
            onOpenSearch = { searching = true },
            onCloseSearch = {
                searching = false
                query = ""
                keyboard?.hide()
            },
            onBack = onBack,
            menu = menu,
        )
        FilterChips(modifier = Modifier.padding(bottom = 8.dp)) {
            Chip("All", filter == CallFilter.ALL, { filter = CallFilter.ALL })
            Chip("Failed", filter == CallFilter.FAILED, {
                filter = CallFilter.FAILED
            }, count = searched.count { it.isFailure })
            Chip("Slow", filter == CallFilter.SLOW, {
                filter = CallFilter.SLOW
            }, count = searched.count { it.isSlow() })
            Chip("Mocked", filter == CallFilter.MOCKED, {
                filter = CallFilter.MOCKED
            }, count = searched.count { it.isMocked })
        }
        exportError?.let {
            BugeyeText(
                it,
                BugeyeType.supporting,
                color = colors.dangerText,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        if (filtered.isEmpty()) {
            val none = exchanges.isEmpty()
            EmptyState(
                symbol = if (none) Symbol.Language else Symbol.Search,
                title = if (none) "No calls captured yet" else "No matches",
                message = when {
                    none -> "Use the app and they will appear here."
                    query.isNotBlank() -> "Nothing matches \"$query\"."
                    else -> "No call fits this filter."
                },
            )
            return@Column
        }

        val groups = remember(shown) { minuteGroups(shown) }
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (repeatGroups.isNotEmpty() && filter == CallFilter.ALL && query.isBlank()) {
                    item(key = "repeats") {
                        Callout(
                            symbol = Symbol.Repeat,
                            tone = ToneKind.Amber,
                            title = "Repeated calls",
                            message = "${counted(repeatGroups.size, "endpoint")} called more than once.",
                            trailing = { Link("Review", onShowRepeats) },
                        )
                    }
                }
                groups.forEach { (minute, calls) ->
                    item(key = "h${minute.key}") {
                        BugeyeText(
                            minute.label,
                            BugeyeType.supportingStrong,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                        )
                    }
                    item(key = "g${minute.key}") {
                        ListCard {
                            calls.forEachIndexed { i, call ->
                                // Keyed, so a call arriving above does not hand every row below a new call.
                                key(call.id) {
                                    ArrivalRow(call.id, arrivals) {
                                        ExchangeRow(call, divider = i < calls.lastIndex) { onSelect(call.id) }
                                    }
                                }
                            }
                        }
                    }
                }
                if (visibleCount < filtered.size) {
                    item(key = "load_more") {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            BugeyeButton(
                                "Load ${minOf(LIST_PAGE_SIZE, filtered.size - visibleCount)} more",
                                onClick = { visibleCount += LIST_PAGE_SIZE },
                                style = ButtonStyle.Outline,
                                size = ButtonSize.Small,
                            )
                        }
                    }
                }
            }
            NewRowsPill(newCount, onClick = { scope.launch { listState.animateScrollToItem(0) } })
        }
    }
}

internal class Minute(val key: Long, val label: String)

/** Calls by the minute they started, newest first as given; each label is formatted once, not once per call. */
internal fun minuteGroups(calls: List<HttpExchange>): List<Pair<Minute, List<HttpExchange>>> =
    calls.groupBy { it.startedAtMillis.floorDiv(MINUTE_MILLIS) }.map { (key, inMinute) ->
        Minute(key, minuteFormat.format(Date(key * MINUTE_MILLIS))) to inMinute
    }

private const val MINUTE_MILLIS = 60_000L

@Composable
private fun ExchangeRow(exchange: HttpExchange, divider: Boolean, onClick: () -> Unit) {
    val kind = exchange.tileKind()
    val duration = if (exchange.state ==
        HttpExchange.State.IN_FLIGHT
    ) {
        "In flight"
    } else {
        formatDuration(exchange.durationMillis)
    }
    val note = when {
        exchange.redirectHop -> " · Redirect"
        else -> ""
    }
    ListRow(
        title = exchange.path,
        subtitle = "${exchange.method} · $duration$note",
        leading = {
            StatusTile(exchange.statusLabel(), kind, inFlight = exchange.state == HttpExchange.State.IN_FLIGHT)
        },
        divider = divider,
        chevron = false,
        onClick = onClick,
    )
}

/**
 * The top bar, where the search icon grows into a field and raises the keyboard in one move
 * (about 250 ms, ease out); cancel runs it backwards.
 */
@Composable
private fun SearchTopBar(
    title: String,
    subtitle: String,
    searching: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onBack: () -> Unit,
    menu: List<MenuItem>,
) {
    val reduced = rememberReducedMotion()
    val progress = animateFloatAsState(
        targetValue = if (searching) 1f else 0f,
        animationSpec = tween(if (reduced) 0 else BugeyeMotion.SEARCH_MORPH, easing = BugeyeMotion.ease),
        label = "searchMorph",
    )
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(searching) {
        if (searching) {
            focus.requestFocus()
            keyboard?.show()
        }
    }

    Box(modifier = Modifier.fillMaxWidth().height(BugeyeSpace.topBar)) {
        // Faded while drawing, so the bar and its menu do not recompose on every frame of the morph.
        Box(
            modifier = Modifier.graphicsLayer {
                val fade = (1f - progress.value * 2f).coerceIn(0f, 1f)
                alpha = fade
                clip = fade != 1f
            },
        ) {
            TopBar(
                title = title,
                subtitle = subtitle,
                onBack = onBack,
                actions = {
                    Box(modifier = Modifier.size(BugeyeSpace.touch))
                    OverflowMenu(menu)
                },
            )
        }
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(start = 10.dp, end = 16.dp, top = 7.dp, bottom = 11.dp),
        ) {
            SearchMorph(
                full = maxWidth,
                progress = { progress.value },
                searching = searching,
                query = query,
                onQueryChange = onQueryChange,
                onOpenSearch = onOpenSearch,
                onCloseSearch = onCloseSearch,
                focus = focus,
            )
        }
    }
}

/** The search icon growing into the field; only this recomposes while [progress] runs. */
@Composable
private fun BoxScope.SearchMorph(
    full: Dp,
    progress: () -> Float,
    searching: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    focus: FocusRequester,
) {
    val colors = BugeyeTheme.colors
    val shape = RoundedCornerShape(BugeyeRadius.pill)
    val progress = progress()
    val closed = BugeyeSpace.touch
    val width = closed + (full - closed) * progress
    // The icon rests where the bar's own search action would be, beside the menu.
    val restingEnd = (BugeyeSpace.touch + BugeyeSpace.s8) * (1f - progress)
    Row(
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .offset(x = -restingEnd)
            .width(width)
            .height(BugeyeSpace.touch)
            .clip(shape)
            .background(colors.surface.copy(alpha = progress), shape)
            .border(1.dp, colors.border.copy(alpha = progress), shape)
            .then(if (searching) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpenSearch))
            .semantics { if (!searching) contentDescription = "Search" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(BugeyeSpace.touch), contentAlignment = Alignment.Center) {
            Icon(
                Symbol.Search,
                if (searching) colors.textTertiary else colors.textPrimary,
                size =
                    24.dp - 6.dp * progress,
            )
        }
        // Composed as soon as search opens, so the field can take focus and raise the keyboard.
        if (searching || progress > 0.02f) {
            Box(modifier = Modifier.weight(1f).alpha(progress)) {
                if (query.isEmpty()) {
                    BugeyeText(
                        "Path, method, host or status",
                        BugeyeType.search,
                        color = colors.textTertiary,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = BugeyeType.search.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentText),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            Box(
                modifier = Modifier
                    .size(BugeyeSpace.touch)
                    .alpha(progress)
                    .clickable(role = Role.Button, onClick = onCloseSearch)
                    .semantics { contentDescription = "Cancel search" },
                contentAlignment = Alignment.Center,
            ) { Icon(Symbol.Close, colors.textSecondary, size = 18.dp) }
        }
    }
}
