package dev.bugeye.runtime.core

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.bugeye.runtime.connectivity.ConnectivityScreen
import dev.bugeye.runtime.crashes.CrashDetailScreen
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashesList
import dev.bugeye.runtime.events.EventDetailScreen
import dev.bugeye.runtime.events.EventsList
import dev.bugeye.runtime.events.GlobalPropertiesScreen
import dev.bugeye.runtime.export.ShareSessionScreen
import dev.bugeye.runtime.flags.FlagsScreen
import dev.bugeye.runtime.launcher.LauncherNotification
import dev.bugeye.runtime.links.LinkLauncherScreen
import dev.bugeye.runtime.mocking.MockEditorScreen
import dev.bugeye.runtime.mocking.MockListScreen
import dev.bugeye.runtime.network.ExchangeDetailScreen
import dev.bugeye.runtime.network.TrafficListScreen
import dev.bugeye.runtime.perf.PerfScreen
import dev.bugeye.runtime.perf.rememberPerfBadge
import dev.bugeye.runtime.startup.LaunchStatsScreen
import dev.bugeye.runtime.storage.PrefsEditorScreen
import dev.bugeye.runtime.theme.BodyText
import dev.bugeye.runtime.theme.BugeyeConfirmDialog
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.CaptionText
import dev.bugeye.runtime.theme.HeadlineText
import dev.bugeye.runtime.theme.PillTabRow
import dev.bugeye.runtime.theme.ScreenTitleBar
import dev.bugeye.runtime.theme.TitleText
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.webview.WebTrailScreen
import dev.bugeye.runtime.webview.WebVisitDetailScreen

/** A local state machine, not a nav library, since this UI never leaves the activity. */
@Composable
internal fun HubScreen() {
    var route by rememberSaveable { mutableStateOf(ROUTE_HOME) }
    var selectedExchangeId by rememberSaveable { mutableStateOf(-1L) }
    var editingRuleId by rememberSaveable { mutableStateOf<String?>(null) }
    var prefillExchangeId by rememberSaveable { mutableStateOf(-1L) }

    var selectedLogId by rememberSaveable { mutableStateOf(-1L) }
    var selectedCrashId by rememberSaveable { mutableStateOf("") }
    var crashDetailBack by rememberSaveable { mutableStateOf(ROUTE_ACTIVITY) }
    var selectedWebVisitId by rememberSaveable { mutableStateOf("") }
    // Lives here because the Activity screen leaves composition while a detail is open.
    var activityTab by rememberSaveable { mutableIntStateOf(0) }

    // "Mock this call" came from a call, so leaving the editor returns there.
    val mockEditorExit = if (prefillExchangeId >= 0) ROUTE_NETWORK_DETAIL else ROUTE_MOCKS
    var mockEditorDirty by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    val crashDetailTitle = when (BugeyeHub.instance?.crashLog?.findById(selectedCrashId)?.kind) {
        CrashKind.HANG -> "Freeze"
        CrashKind.ABNORMAL_EXIT -> "Abnormal exit"
        else -> "Crash"
    }
    val goBack = {
        if (route == ROUTE_MOCK_EDIT && mockEditorDirty) {
            askDiscard = true
        } else {
            route = when (route) {
                ROUTE_NETWORK_DETAIL -> ROUTE_NETWORK
                ROUTE_MOCK_EDIT -> mockEditorExit
                ROUTE_EVENT_DETAIL, ROUTE_GLOBAL_PROPERTIES -> ROUTE_ACTIVITY
                ROUTE_CRASH_DETAIL -> crashDetailBack
                ROUTE_WEB_DETAIL -> ROUTE_WEB_TRAIL
                else -> ROUTE_HOME
            }
        }
    }
    BackHandler(enabled = route != ROUTE_HOME, onBack = goBack)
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

    Surface(modifier = Modifier.fillMaxSize(), color = SurfaceColor) {
        // Insets are applied once here, and the Surface stays edge-to-edge so the bars stay dark.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (route != ROUTE_HOME) {
                    ScreenTitleBar(title = titleFor(route, editingRuleId, crashDetailTitle), onBack = goBack)
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (route) {
                        ROUTE_NETWORK -> TrafficListScreen(
                            onSelect = { id ->
                                selectedExchangeId = id
                                route = ROUTE_NETWORK_DETAIL
                            },
                        )

                        ROUTE_NETWORK_DETAIL -> ExchangeDetailScreen(
                            exchangeId = selectedExchangeId,
                            onMockThisCall = {
                                editingRuleId = null
                                prefillExchangeId = selectedExchangeId
                                route = ROUTE_MOCK_EDIT
                            },
                        )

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

                        else -> HomeContent(
                            onOpenNetwork = { route = ROUTE_NETWORK },
                            onOpenMocks = { route = ROUTE_MOCKS },
                            onOpenActivity = { route = ROUTE_ACTIVITY },
                            onOpenWebTrail = { route = ROUTE_WEB_TRAIL },
                            onOpenLinks = { route = ROUTE_LINKS },
                            onOpenLaunchStats = { route = ROUTE_LAUNCH_STATS },
                            onOpenPerf = { route = ROUTE_PERF },
                            onOpenFlags = { route = ROUTE_FLAGS },
                            onOpenPrefs = { route = ROUTE_PREFS },
                            onOpenConnectivity = { route = ROUTE_CONNECTIVITY },
                            onOpenShare = { route = ROUTE_SHARE },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeContent(
    onOpenNetwork: () -> Unit,
    onOpenMocks: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenWebTrail: () -> Unit,
    onOpenLinks: () -> Unit,
    onOpenLaunchStats: () -> Unit,
    onOpenPerf: () -> Unit,
    onOpenFlags: () -> Unit,
    onOpenPrefs: () -> Unit,
    onOpenConnectivity: () -> Unit,
    onOpenShare: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        HeadlineText(text = "Bugeye", color = OnSurfaceColor)
        VGap.H4()
        BodyText(text = "Internal builds only", color = OnSurfaceMutedColor)
        VGap.H24()

        NotificationPermissionRow()

        ToolEntry(
            title = "Network",
            subtitle = "Inspect API calls, mock and tweak responses",
            status = null,
            onClick = onOpenNetwork,
        )
        VGap.H12()
        ToolEntry(
            title = "Mock rules",
            subtitle = "Serve canned responses, errors and latency without a backend",
            status = null,
            onClick = onOpenMocks,
        )
        VGap.H12()
        ToolEntry(
            title = "Activity",
            subtitle = "Events and crashes recorded by the host app",
            status = null,
            onClick = onOpenActivity,
        )
        VGap.H12()
        ToolEntry(
            title = "WebView history",
            subtitle = "Every WebView the app opened — final URL, local storage and token",
            status = null,
            onClick = onOpenWebTrail,
        )
        VGap.H12()
        ToolEntry(
            title = "Links",
            subtitle = "Fire any registered link straight into the app",
            status = null,
            onClick = onOpenLinks,
        )
        VGap.H12()
        ToolEntry(
            title = "Launch stats",
            subtitle = "Launch stats — cold/warm/hot start and time to fully drawn",
            status = null,
            onClick = onOpenLaunchStats,
        )
        VGap.H12()
        ToolEntry(
            title = "Performance",
            subtitle = "Live CPU, memory and frame rate, freezes and abnormal exits",
            status = rememberPerfBadge(),
            onClick = onOpenPerf,
        )
        VGap.H12()
        ToolEntry(
            title = "Flags",
            subtitle = "Switch in-progress features on for this device",
            status = null,
            onClick = onOpenFlags,
        )
        VGap.H12()
        ToolEntry(
            title = "Preferences",
            subtitle = "View, edit or delete any stored preference",
            status = null,
            onClick = onOpenPrefs,
        )
        VGap.H12()
        ToolEntry(
            title = "Connectivity",
            subtitle = "Test the connection to a host from this device, on this network",
            status = null,
            onClick = onOpenConnectivity,
        )
        VGap.H12()
        ToolEntry(
            title = "Share session",
            subtitle = "Bundle network calls, events, crashes and more into one file to send",
            status = null,
            onClick = onOpenShare,
        )
    }
}

/** Android 13+ needs this grant before the entry notification can appear. */
@Composable
private fun NotificationPermissionRow() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    var granted by remember { mutableStateOf(LauncherNotification.hasPermission(context)) }
    // The grant can change in system settings while this screen waits in the background.
    val owner = context as? LifecycleOwner
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = LauncherNotification.hasPermission(context)
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    var denied by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
        if (ok) BugeyeHub.instance?.refreshNotification()
    }
    val wanted = BugeyeHub.instance?.config?.showNotification ?: false
    if (granted || !wanted) return

    ToolEntry(
        title = "Show Bugeye in notifications",
        subtitle = if (denied) {
            "Permission was declined. Tap to open the app's notification settings."
        } else {
            "Allow notifications to keep a Bugeye shortcut in the shade."
        },
        status = null,
        onClick = {
            if (denied) {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            } else {
                launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        },
    )
    VGap.H12()
}

@Composable
private fun ToolEntry(title: String, subtitle: String, status: String?, onClick: (() -> Unit)? = null) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        shape = RoundedCornerShape(12.dp),
        color = CardColor,
    ) {
        Column(
            modifier = Modifier
                .background(CardColor)
                .padding(16.dp),
        ) {
            TitleText(text = title, color = OnSurfaceColor)
            VGap.H4()
            CaptionText(text = subtitle, color = OnSurfaceMutedColor)
            if (status != null) {
                VGap.H8()
                CaptionText(text = status, color = PendingColor)
            }
        }
    }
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

private val SurfaceColor: Color get() = BugeyeTheme.colors.canvas
private val CardColor: Color get() = BugeyeTheme.colors.surface
private val OnSurfaceColor: Color get() = BugeyeTheme.colors.textPrimary
private val OnSurfaceMutedColor: Color get() = BugeyeTheme.colors.textSecondary
private val PendingColor: Color get() = BugeyeTheme.colors.accentText

@Composable
private fun ActivityScreen(
    tab: Int,
    onTabChange: (Int) -> Unit,
    onSelectEvent: (Long) -> Unit,
    onSelectCrash: (String) -> Unit,
    onOpenGlobalProperties: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        PillTabRow(
            tabs = listOf("Events", "Crashes"),
            selectedIndex = tab,
            onSelect = onTabChange,
        )
        if (tab == 0) {
            EventsList(onSelect = onSelectEvent, onOpenGlobalProperties = onOpenGlobalProperties)
        } else {
            CrashesList(onSelectCrash)
        }
    }
}
