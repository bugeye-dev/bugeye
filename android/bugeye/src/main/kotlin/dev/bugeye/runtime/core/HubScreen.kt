package dev.bugeye.runtime.core

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.ExperimentalTransitionApi
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.bugeye.runtime.bridge.BridgeApprovalPrompt
import dev.bugeye.runtime.bridge.SettingsScreen
import dev.bugeye.runtime.connectivity.ConnectivityScreen
import dev.bugeye.runtime.crashes.CrashDetailScreen
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashesList
import dev.bugeye.runtime.events.EventDetailScreen
import dev.bugeye.runtime.events.EventsList
import dev.bugeye.runtime.events.GlobalPropertiesScreen
import dev.bugeye.runtime.export.ShareSessionScreen
import dev.bugeye.runtime.flags.FlagsScreen
import dev.bugeye.runtime.launcher.FailureTarget
import dev.bugeye.runtime.launcher.LauncherNotification
import dev.bugeye.runtime.launcher.PanelRequest
import dev.bugeye.runtime.links.LinkLauncherScreen
import dev.bugeye.runtime.mocking.MockEditorScreen
import dev.bugeye.runtime.mocking.MockListScreen
import dev.bugeye.runtime.network.ExchangeDetailScreen
import dev.bugeye.runtime.network.TrafficListScreen
import dev.bugeye.runtime.perf.PerfScreen
import dev.bugeye.runtime.startup.LaunchStatsScreen
import dev.bugeye.runtime.storage.PrefsEditorScreen
import dev.bugeye.runtime.theme.BackGestureFrame
import dev.bugeye.runtime.theme.BugeyeConfirmDialog
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.EmptyState
import dev.bugeye.runtime.theme.Screen
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.TabContent
import dev.bugeye.runtime.theme.Tabs
import dev.bugeye.runtime.theme.ThemeFadeHost
import dev.bugeye.runtime.theme.backGestureTransition
import dev.bugeye.runtime.theme.rememberReducedMotion
import dev.bugeye.runtime.theme.routeTransition
import dev.bugeye.runtime.tools.PrefillRequest
import dev.bugeye.runtime.tools.ScreenTool
import dev.bugeye.runtime.tools.ToolBoard
import dev.bugeye.runtime.tools.ToolFormScreen
import dev.bugeye.runtime.tools.ToolRunner
import dev.bugeye.runtime.tools.ToolSectionScreen
import dev.bugeye.runtime.tools.ToolScreenPage
import dev.bugeye.runtime.tools.ToolSession
import dev.bugeye.runtime.webview.WebTrailScreen
import dev.bugeye.runtime.webview.WebVisitDetailScreen
import dev.bugeye.tools.FormTool
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

/** A local state machine, not a nav library, since this UI never leaves the activity. */
@OptIn(ExperimentalTransitionApi::class)
@Composable
internal fun HubScreen(identity: AppIdentity? = null) {
    // A peek on the bubble can ask for a call or crash straight away; it is taken once, as the panel is created.
    val first = remember { PanelRequest.take() }
    var route by rememberSaveable {
        mutableStateOf(
            when (first) {
                is FailureTarget.Call -> ROUTE_NETWORK_DETAIL
                is FailureTarget.Crash -> ROUTE_CRASH_DETAIL
                null -> ROUTE_HOME
            },
        )
    }
    var selectedExchangeId by rememberSaveable { mutableStateOf((first as? FailureTarget.Call)?.id ?: -1L) }
    var editingRuleId by rememberSaveable { mutableStateOf<String?>(null) }
    var prefillExchangeId by rememberSaveable { mutableStateOf(-1L) }

    var selectedLogId by rememberSaveable { mutableStateOf(-1L) }
    var selectedCrashId by rememberSaveable { mutableStateOf((first as? FailureTarget.Crash)?.id.orEmpty()) }
    var crashDetailBack by rememberSaveable { mutableStateOf(ROUTE_ACTIVITY) }
    var selectedWebVisitId by rememberSaveable { mutableStateOf("") }
    // Lives here because the Activity screen leaves composition while a detail is open.
    var activityTab by rememberSaveable { mutableIntStateOf(0) }
    var toolSection by rememberSaveable { mutableStateOf("") }
    var toolId by rememberSaveable { mutableStateOf("") }
    var toolBack by rememberSaveable { mutableStateOf(ROUTE_HOME) }
    var formPrefill by remember { mutableStateOf<PrefillRequest?>(null) }
    val toolBoard by remember { BugeyeHub.instance?.tools?.board ?: MutableStateFlow(ToolBoard()) }.collectAsState()
    val toolRunner = remember { BugeyeHub.instance?.toolRunner ?: ToolRunner() }
    val toolScope = rememberCoroutineScope()
    val toolSession = remember { ToolSession(toolRunner, toolScope) }

    // "Mock this call" came from a call, so leaving the editor returns there.
    val mockEditorExit = if (prefillExchangeId >= 0) ROUTE_NETWORK_DETAIL else ROUTE_MOCKS
    var mockEditorDirty by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    val crashDetailTitle = when (BugeyeHub.instance?.crashLog?.findById(selectedCrashId)?.kind) {
        CrashKind.HANG -> "Freeze"
        CrashKind.ABNORMAL_EXIT -> "Abnormal exit"
        else -> "Crash"
    }
    val parentRoute = parentOf(route, mockEditorExit, crashDetailBack, toolBack)
    val goBack = {
        if (route == ROUTE_MOCK_EDIT && mockEditorDirty) askDiscard = true else route = parentRoute
    }
    val routeState = remember { SeekableTransitionState(route) }
    // Set while the system back gesture drives the screens, so they scale and fade instead of sliding.
    var gestureBack by remember { mutableStateOf(false) }
    PredictiveBackHandler(enabled = route != ROUTE_HOME) { progress ->
        val seekable = !(route == ROUTE_MOCK_EDIT && mockEditorDirty)
        try {
            progress.collect { event ->
                if (seekable) {
                    gestureBack = true
                    routeState.seekTo(event.progress, parentRoute)
                }
            }
            goBack()
            if (route == routeState.currentState) routeState.snapTo(route)
        } catch (cancelled: CancellationException) {
            routeState.snapTo(route)
            gestureBack = false
            throw cancelled
        }
    }
    LaunchedEffect(route) {
        // Results live until their section closes.
        if (route == ROUTE_HOME) toolSession.clearResults()
        routeState.animateTo(route)
        gestureBack = false
    }
    // The panel was already open when the bubble's peek asked for something.
    val request = PanelRequest.pending
    LaunchedEffect(request) {
        when (val target = PanelRequest.take()) {
            is FailureTarget.Call -> {
                selectedExchangeId = target.id
                route = ROUTE_NETWORK_DETAIL
            }

            is FailureTarget.Crash -> {
                selectedCrashId = target.id
                crashDetailBack = ROUTE_ACTIVITY
                route = ROUTE_CRASH_DETAIL
            }

            null -> Unit
        }
    }
    if (askDiscard) {
        BugeyeConfirmDialog(
            title = "Discard changes?",
            message = "Your edits to this rule have not been saved.",
            confirmLabel = "Discard",
            dismissLabel = "Keep editing",
            onConfirm = {
                askDiscard = false
                mockEditorDirty = false
                route = mockEditorExit
            },
            onDismiss = { askDiscard = false },
        )
    }

    val context = LocalContext.current
    val usage = remember { ToolUsage(context) }
    val homeLayout = BugeyeHub.instance?.homeLayout
    val layout by (homeLayout?.layout ?: remember { MutableStateFlow(HomeLayout()) }).collectAsState()
    // Ranked once as the panel opens: tiles never move while it is showing.
    var tileIds by rememberSaveable { mutableStateOf(usage.rankOnOpen().map { it.id }) }
    // Remembered, so Home can skip when the hub recomposes for a route change.
    val tiles = remember(tileIds) { tileIds.mapNotNull(Tool::byId) }

    BridgeApprovalPrompt()
    ThemeFadeHost {
        Surface(modifier = Modifier.fillMaxSize(), color = BugeyeTheme.colors.canvas) {
            // Insets are applied once here, and the Surface stays edge-to-edge so the bars match the canvas.
            Box(modifier = Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                val holder = rememberSaveableStateHolder()
                val reduced = rememberReducedMotion()
                rememberTransition(routeState, label = "route").AnimatedContent(
                    transitionSpec = {
                        if (gestureBack) {
                            backGestureTransition()
                        } else {
                            routeTransition(forward = routeDepth(targetState) >= routeDepth(initialState), reduced)
                        }
                    },
                ) { target ->
                    // Each route keeps its own saved state, so a list is where it was left after a detail and back.
                    holder.SaveableStateProvider(target) {
                        BackGestureFrame(
                            active = { gestureBack },
                            incoming = { target == routeState.targetState },
                            reduced = reduced,
                        ) {
                            if (target == ROUTE_HOME) {
                                HomeScreen(
                                    identity = identity ?: remember { AppIdentity.cached(context) },
                                    tiles = tiles,
                                    onOpen = { tool ->
                                        usage.recordOpen(tool)
                                        route = routeOf(tool)
                                    },
                                    onShare = { route = ROUTE_SHARE },
                                    layout = layout,
                                    onLayoutChange = { homeLayout?.save(it) },
                                    onSettings = { route = ROUTE_SETTINGS },
                                    toolSections = toolBoard.sections,
                                    onOpenSection = { section ->
                                        toolSection = section.title
                                        val screen = section.singleScreen
                                        if (screen != null) {
                                            toolId = screen.id
                                            toolBack = ROUTE_HOME
                                            route = ROUTE_TOOL_SCREEN
                                        } else {
                                            route = ROUTE_TOOLS
                                        }
                                    },
                                )
                            } else if (target == ROUTE_TOOLS) {
                                val section = toolBoard.section(toolSection)
                                if (section == null) {
                                    Screen(title = toolSection, onBack = goBack) {
                                        EmptyState(Symbol.Info, "Nothing here", "The app removed these tools.")
                                    }
                                } else {
                                    ToolSectionScreen(section, toolSession, toolRunner, onBack = goBack, onOpen = { tool ->
                                        toolId = tool.id
                                        formPrefill = null
                                        toolBack = ROUTE_TOOLS
                                        route = if (tool is ScreenTool) ROUTE_TOOL_SCREEN else ROUTE_TOOL_FORM
                                    })
                                }
                            } else if (target == ROUTE_TOOL_FORM) {
                                val form = toolBoard.find(toolId) as? FormTool
                                if (form == null) {
                                    Screen(title = "Form", onBack = goBack) {
                                        EmptyState(Symbol.Info, "Nothing here", "The app removed this form.")
                                    }
                                } else {
                                    ToolFormScreen(form, toolSession, toolRunner, formPrefill, onBack = goBack)
                                }
                            } else if (target == ROUTE_TOOL_SCREEN) {
                                val screen = toolBoard.find(toolId) as? ScreenTool
                                if (screen == null) {
                                    Screen(title = toolSection, onBack = goBack) {
                                        EmptyState(Symbol.Info, "Nothing here", "The app removed this screen.")
                                    }
                                } else {
                                    ToolScreenPage(screen, onBack = goBack)
                                }
                            } else if (target == ROUTE_NETWORK_DETAIL) {
                                ExchangeDetailScreen(
                                    exchangeId = selectedExchangeId,
                                    onBack = goBack,
                                    onMockThisCall = {
                                        editingRuleId = null
                                        prefillExchangeId = selectedExchangeId
                                        route = ROUTE_MOCK_EDIT
                                    },
                                    onCallAction = { request ->
                                        toolId = request.action.form
                                        formPrefill = request
                                        toolBack = ROUTE_NETWORK_DETAIL
                                        route = ROUTE_TOOL_FORM
                                    },
                                )
                            } else if (target == ROUTE_NETWORK) {
                                TrafficListScreen(
                                    onBack = goBack,
                                    onSelect = { id ->
                                        selectedExchangeId = id
                                        route = ROUTE_NETWORK_DETAIL
                                    },
                                )
                            } else {
                                Screen(title = titleFor(target, editingRuleId, crashDetailTitle), onBack = goBack) {
                                    when (target) {
                                        ROUTE_MOCKS -> MockListScreen(
                                            onEdit = { id ->
                                                editingRuleId = id
                                                prefillExchangeId = -1L
                                                route = ROUTE_MOCK_EDIT
                                            },
                                        )

                                        ROUTE_MOCK_EDIT -> MockEditorScreen(
                                            ruleId = editingRuleId,
                                            prefillFromExchangeId = prefillExchangeId,
                                            onDone = { route = mockEditorExit },
                                            onCancel = goBack,
                                            onDirtyChange = { mockEditorDirty = it },
                                        )

                                        ROUTE_ACTIVITY -> ActivityScreen(
                                            tab = activityTab,
                                            onTabChange = { activityTab = it },
                                            onSelectEvent = { id ->
                                                selectedLogId = id
                                                route = ROUTE_EVENT_DETAIL
                                            },
                                            onSelectCrash = { id ->
                                                selectedCrashId = id
                                                crashDetailBack = ROUTE_ACTIVITY
                                                route = ROUTE_CRASH_DETAIL
                                            },
                                            onOpenGlobalProperties = { route = ROUTE_GLOBAL_PROPERTIES },
                                        )

                                        ROUTE_GLOBAL_PROPERTIES -> GlobalPropertiesScreen()

                                        ROUTE_EVENT_DETAIL -> EventDetailScreen(selectedLogId)

                                        ROUTE_CRASH_DETAIL -> CrashDetailScreen(selectedCrashId)

                                        ROUTE_WEB_TRAIL -> WebTrailScreen(
                                            onSelect = { id ->
                                                selectedWebVisitId = id
                                                route = ROUTE_WEB_DETAIL
                                            },
                                        )

                                        ROUTE_WEB_DETAIL -> WebVisitDetailScreen(selectedWebVisitId)

                                        ROUTE_LINKS -> LinkLauncherScreen()

                                        ROUTE_LAUNCH_STATS -> LaunchStatsScreen()

                                        ROUTE_PERF -> PerfScreen(
                                            onSelect = { id ->
                                                selectedCrashId = id
                                                crashDetailBack = ROUTE_PERF
                                                route = ROUTE_CRASH_DETAIL
                                            },
                                        )

                                        ROUTE_FLAGS -> FlagsScreen()

                                        ROUTE_PREFS -> PrefsEditorScreen()

                                        ROUTE_CONNECTIVITY -> ConnectivityScreen()

                                        ROUTE_SHARE -> ShareSessionScreen()

                                        ROUTE_SETTINGS -> SettingsScreen()

                                        else -> Unit
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Where back from [route] lands; the editor and crash detail return to wherever they were opened from. */
internal fun parentOf(
    route: String,
    mockEditorExit: String,
    crashDetailBack: String,
    toolBack: String = ROUTE_HOME,
): String = when (route) {
    ROUTE_NETWORK_DETAIL -> ROUTE_NETWORK
    ROUTE_MOCK_EDIT -> mockEditorExit
    ROUTE_EVENT_DETAIL, ROUTE_GLOBAL_PROPERTIES -> ROUTE_ACTIVITY
    ROUTE_CRASH_DETAIL -> crashDetailBack
    ROUTE_WEB_DETAIL -> ROUTE_WEB_TRAIL
    ROUTE_TOOL_FORM, ROUTE_TOOL_SCREEN -> toolBack
    else -> ROUTE_HOME
}

/** How deep a route sits: Home, then a tool, then a call, event, crash or editor inside it. */
internal fun routeDepth(route: String): Int = when (route) {
    ROUTE_HOME -> 0

    ROUTE_NETWORK_DETAIL, ROUTE_MOCK_EDIT, ROUTE_EVENT_DETAIL, ROUTE_GLOBAL_PROPERTIES,
    ROUTE_CRASH_DETAIL, ROUTE_WEB_DETAIL, ROUTE_TOOL_FORM, ROUTE_TOOL_SCREEN,
    -> 2

    else -> 1
}

private fun routeOf(tool: Tool): String = when (tool) {
    Tool.NETWORK -> ROUTE_NETWORK
    Tool.MOCKS -> ROUTE_MOCKS
    Tool.ACTIVITY -> ROUTE_ACTIVITY
    Tool.WEB_TRAIL -> ROUTE_WEB_TRAIL
    Tool.LINKS -> ROUTE_LINKS
    Tool.LAUNCH_STATS -> ROUTE_LAUNCH_STATS
    Tool.PERF -> ROUTE_PERF
    Tool.FLAGS -> ROUTE_FLAGS
    Tool.PREFS -> ROUTE_PREFS
    Tool.CONNECTIVITY -> ROUTE_CONNECTIVITY
}

private fun titleFor(route: String, editingRuleId: String?, crashDetailTitle: String): String = when (route) {
    ROUTE_NETWORK -> "Network"
    ROUTE_NETWORK_DETAIL -> "Request"
    ROUTE_MOCKS -> "Mock rules"
    ROUTE_MOCK_EDIT -> if (editingRuleId == null) "New mock rule" else "Edit mock rule"
    ROUTE_ACTIVITY -> "Activity"
    ROUTE_EVENT_DETAIL -> "Event"
    ROUTE_GLOBAL_PROPERTIES -> "Global properties"
    ROUTE_CRASH_DETAIL -> crashDetailTitle
    ROUTE_WEB_TRAIL -> "WebView history"
    ROUTE_WEB_DETAIL -> "WebView"
    ROUTE_LINKS -> "Links"
    ROUTE_LAUNCH_STATS -> "Launch stats"
    ROUTE_PERF -> "Performance"
    ROUTE_FLAGS -> "Flags"
    ROUTE_PREFS -> "Preferences"
    ROUTE_CONNECTIVITY -> "Connectivity"
    ROUTE_SHARE -> "Share session"
    ROUTE_SETTINGS -> "Settings"
    else -> "Bugeye"
}

private const val ROUTE_HOME = "home"
private const val ROUTE_NETWORK = "network"
private const val ROUTE_NETWORK_DETAIL = "network_detail"
private const val ROUTE_MOCKS = "mocks"
private const val ROUTE_MOCK_EDIT = "mock_edit"
private const val ROUTE_ACTIVITY = "activity"
private const val ROUTE_EVENT_DETAIL = "event_detail"
private const val ROUTE_GLOBAL_PROPERTIES = "global_properties"
private const val ROUTE_CRASH_DETAIL = "crash_detail"
private const val ROUTE_WEB_TRAIL = "web_trail"
private const val ROUTE_WEB_DETAIL = "web_detail"
private const val ROUTE_LINKS = "links"
private const val ROUTE_LAUNCH_STATS = "launch_stats"
private const val ROUTE_PERF = "performance"
private const val ROUTE_FLAGS = "flags"
private const val ROUTE_PREFS = "prefs"
private const val ROUTE_CONNECTIVITY = "connectivity"
private const val ROUTE_SHARE = "share"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_TOOLS = "tools"
private const val ROUTE_TOOL_FORM = "tool_form"
private const val ROUTE_TOOL_SCREEN = "tool_screen"

@Composable
private fun ActivityScreen(
    tab: Int,
    onTabChange: (Int) -> Unit,
    onSelectEvent: (Long) -> Unit,
    onSelectCrash: (String) -> Unit,
    onOpenGlobalProperties: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Tabs(
            labels = listOf("Events", "Crashes"),
            selected = tab,
            onSelect = onTabChange,
            fillWidth = false,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        TabContent(tab, modifier = Modifier.weight(1f)) { shown ->
            if (shown == 0) {
                EventsList(onSelect = onSelectEvent, onOpenGlobalProperties = onOpenGlobalProperties)
            } else {
                CrashesList(onSelectCrash)
            }
        }
    }
}
