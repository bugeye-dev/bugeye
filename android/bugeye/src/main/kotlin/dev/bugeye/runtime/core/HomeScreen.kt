package dev.bugeye.runtime.core

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.bugeye.runtime.bridge.AiConnectedChip
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.launcher.Failures
import dev.bugeye.runtime.launcher.LauncherNotification
import dev.bugeye.runtime.perf.rememberPerfUnseen
import dev.bugeye.runtime.theme.BadgeTone
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeSpace
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.ButtonSize
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.Tile
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.ToolSquare
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.runtime.tools.ToolSection
import dev.bugeye.runtime.tools.sectionLetter
import dev.bugeye.runtime.tools.sectionTone
import dev.bugeye.runtime.tools.symbol

/** Who is being debugged: the host app's name, version (build), package, build type, device and system. */
internal class AppIdentity(
    val name: String,
    val version: String,
    val buildType: String,
    val packageName: String,
    val device: String,
    val system: String,
    private val loadIcon: () -> Drawable? = { null },
) {
    val monogram: String get() = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "B"

    @Volatile private var drawn: IconArt? = null

    /** Draws the launcher icon once; the first call can take a few milliseconds, so keep it off the main thread. */
    fun icon(px: Int): IconArt = iconIfDrawn(px) ?: IconArt.draw(runCatching(loadIcon).getOrNull(), px).also {
        drawn = it
    }

    fun iconIfDrawn(px: Int): IconArt? = drawn?.takeIf { it.px == px }

    companion object {
        @Volatile private var cached: AppIdentity? = null

        /** Read once per process, since it cannot change while the app runs. */
        fun cached(context: Context): AppIdentity = cached ?: read(context).also { cached = it }

        @Suppress("DEPRECATION")
        fun read(context: Context): AppIdentity {
            val pm = context.packageManager
            val info = context.applicationInfo
            val name = runCatching { info.loadLabel(pm).toString() }.getOrDefault(context.packageName)
            val pkg = runCatching { pm.getPackageInfo(context.packageName, 0) }.getOrNull()
            val build = pkg?.let {
                if (Build.VERSION.SDK_INT >=
                    Build.VERSION_CODES.P
                ) {
                    it.longVersionCode
                } else {
                    it.versionCode.toLong()
                }
            }
            val version = listOfNotNull(pkg?.versionName, build?.takeIf { it > 0 }?.let { "($it)" })
                .joinToString(" ").ifBlank { "—" }
            val type = if (info.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) "Debug" else "Release"
            return AppIdentity(
                name = name,
                version = version,
                buildType = type,
                packageName = context.packageName,
                device = Build.MODEL.orEmpty().ifBlank { "—" },
                system = "Android ${Build.VERSION.RELEASE}",
                // An app without an icon of its own gets the platform default, which says nothing.
                loadIcon = { if (info.icon == 0) null else pm.getApplicationIcon(context.packageName) },
            )
        }
    }
}

/** The home: the app header, four large tiles, then the rest as small squares. */
@Composable
internal fun HomeScreen(
    identity: AppIdentity,
    tiles: List<Tool>,
    onOpen: (Tool) -> Unit,
    onShare: () -> Unit,
    toolSections: List<ToolSection> = emptyList(),
    onOpenSection: (ToolSection) -> Unit = {},
    layout: HomeLayout = HomeLayout(),
    onLayoutChange: (HomeLayout) -> Unit = {},
    onSettings: () -> Unit = {},
) {
    // The ranked tiles lead, then the rest in default order; the saved layout reorders that list.
    val defaults = remember(tiles) { tiles + ToolRanking.more(tiles) }
    val shown = layout.arrange(defaults.map { it.id }).shown.mapNotNull(Tool::byId)
    val sections = layout.arrange(toolSections.map { HomeLayout.sectionId(it.title) }).shown
        .mapNotNull { id -> toolSections.firstOrNull { HomeLayout.sectionId(it.title) == id } }
    var editing by rememberSaveable { mutableStateOf(false) }
    if (editing) {
        HomeEditScreen(
            tools = defaults,
            sections = toolSections,
            layout = layout,
            facts = rememberToolFacts(),
            onDone = {
                editing = false
                onLayoutChange(it)
            },
            onReset = { onLayoutChange(HomeLayout()) },
            onCancel = { editing = false },
        )
        return
    }
    Box(modifier = Modifier.fillMaxSize()) {
        val facts = rememberToolFacts()
        Column(modifier = Modifier.fillMaxSize()) {
            HomeTopBar(onEditLayout = { editing = true }, onSettings = onSettings)
            HomeBody(
                identity,
                shown.take(ToolRanking.TILES),
                shown.drop(ToolRanking.TILES),
                facts,
                onOpen,
                sections,
                onOpenSection,
            )
        }
        ShareBar(onShare, Modifier.align(Alignment.BottomCenter))
    }
}

/** The "AI connected" chip while an agent is on, then Settings, the menu and the appearance toggle at the trailing end. */
@Composable
private fun HomeTopBar(onEditLayout: () -> Unit, onSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, end = 6.dp).testTag(HOME_TOP_BAR_TAG),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AiConnectedChip()
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .size(BugeyeSpace.touch)
                .clickable(role = Role.Button, onClick = onSettings)
                .semantics { contentDescription = "Settings" }
                .testTag(SETTINGS_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Symbol.Settings, BugeyeTheme.colors.textPrimary, size = 24.dp)
        }
        HomeMenu(onEditLayout)
        AppearanceToggle()
    }
}

@Composable
private fun HomeMenu(onEditLayout: () -> Unit) {
    val colors = BugeyeTheme.colors
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier = Modifier
                .size(BugeyeSpace.touch)
                .clickable(role = Role.Button) { open = true }
                .semantics { contentDescription = "More options" }
                .testTag(HOME_MENU_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Symbol.MoreVert, colors.textPrimary, size = 24.dp)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(BugeyeRadius.md),
            tonalElevation = 0.dp,
            shadowElevation = 8.dp,
        ) {
            DropdownMenuItem(
                text = { BugeyeText("Edit layout", BugeyeType.bodyStrong, color = colors.textPrimary, maxLines = 1) },
                modifier = Modifier.testTag(EDIT_LAYOUT_TAG),
                onClick = {
                    open = false
                    onEditLayout()
                },
            )
        }
    }
}

internal const val SETTINGS_TAG = "bugeye.settings"

internal const val HOME_TOP_BAR_TAG = "bugeye.homeTopBar"
internal const val HOME_MENU_TAG = "bugeye.homeMenu"
internal const val EDIT_LAYOUT_TAG = "bugeye.homeEditLayout"

@Composable
private fun HomeBody(
    identity: AppIdentity,
    tiles: List<Tool>,
    more: List<Tool>,
    facts: ToolFacts,
    onOpen: (Tool) -> Unit,
    toolSections: List<ToolSection>,
    onOpenSection: (ToolSection) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            // Clears the share bar: its fade, the 52 dp button and its margin.
            .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 108.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        AppHeader(identity)
        NotificationPermissionRow()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            tiles.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    pair.forEach { tool ->
                        val fact = facts.of(tool)
                        Tile(
                            symbol = tool.symbol,
                            tone = tool.tone,
                            title = tool.title,
                            subtitle = fact.line,
                            badge = fact.attention,
                            badgeTone = if (fact.failing) BadgeTone.Danger else BadgeTone.Accent,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpen(tool) },
                        )
                    }
                }
            }
        }
        if (toolSections.isNotEmpty()) YourTools(toolSections, onOpenSection)
        if (more.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BugeyeText("More tools", BugeyeType.supportingStrong, color = BugeyeTheme.colors.textSecondary)
                more.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        row.forEach { tool ->
                            ToolSquare(tool.symbol, tool.tone, tool.title, modifier = Modifier.weight(1f), onClick = {
                                onOpen(tool)
                            })
                        }
                        repeat(3 - row.size) { Column(modifier = Modifier.weight(1f)) {} }
                    }
                }
            }
        }
    }
}

/** The app's own tools: one box per section, three across, in the order the sections were first registered. */
@Composable
private fun YourTools(sections: List<ToolSection>, onOpen: (ToolSection) -> Unit) {
    Column(modifier = Modifier.testTag(YOUR_TOOLS_TAG), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BugeyeText("Your tools", BugeyeType.supportingStrong, color = BugeyeTheme.colors.textSecondary)
        sections.withIndex().chunked(3).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { (index, section) ->
                    ToolSquare(
                        symbol = section.icon?.symbol(),
                        tone = sectionTone(index),
                        title = section.title,
                        modifier = Modifier.weight(1f),
                        letter = sectionLetter(section.title),
                        description = "${section.title}, ${counted(section.items.size, "tool")}",
                        onClick = { onOpen(section) },
                    )
                }
                repeat(3 - row.size) { Column(modifier = Modifier.weight(1f)) {} }
            }
        }
    }
}

internal const val YOUR_TOOLS_TAG = "bugeye.yourTools"

/** Home's one primary action, pinned; the tiles scroll under a short fade into it. */
@Composable
private fun ShareBar(onShare: () -> Unit, modifier: Modifier = Modifier) {
    val canvas = BugeyeTheme.colors.canvas
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .background(Brush.verticalGradient(listOf(canvas.copy(alpha = 0f), canvas))),
        )
        BugeyeButton(
            label = "Share session",
            onClick = onShare,
            leading = Symbol.IosShare,
            modifier = Modifier
                .fillMaxWidth()
                .background(canvas)
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .heightIn(min = 52.dp)
                .testTag(SHARE_TAG),
        )
    }
}

internal const val SHARE_TAG = "bugeye.shareSession"

/** A tool's quiet line, and a pill only when something needs a look; [failing] pills count failures. */
internal class ToolFact(val line: String, val attention: String? = null, val failing: Boolean = false)

internal class ToolFacts(private val byTool: Map<Tool, ToolFact>) {
    fun of(tool: Tool): ToolFact = byTool[tool] ?: ToolFact("")
}

@Composable
private fun rememberToolFacts(): ToolFacts {
    val hub = BugeyeHub.instance
    val perfNew = rememberPerfUnseen()
    if (hub == null) return ToolFacts(emptyMap())
    val calls by hub.traffic.exchanges.collectAsState()
    val events by hub.eventLog.events.collectAsState()
    val crashes by hub.crashLog.records.collectAsState()
    val rules by hub.mockBook.rules.collectAsState()
    val visits by hub.webTrail.sessions.collectAsState()
    val links by hub.links.collectAsState()
    val registered by hub.flagBoard.registered.collectAsState()
    val overrides by hub.flagBoard.overrides.collectAsState()
    val failed = calls.count { it.isFailure }
    val rulesOn = rules.count { it.enabled }
    val flagsOn = registered.count { overrides[it.key] ?: it.defaultEnabled }
    return ToolFacts(
        mapOf(
            Tool.NETWORK to
                ToolFact(counted(calls.size, "call"), if (failed > 0) "$failed failed" else null, failing = true),
            Tool.MOCKS to
                ToolFact("$rulesOn of ${counted(rules.size, "rule")}", if (rulesOn > 0) "$rulesOn on" else null),
            Tool.ACTIVITY to
                ToolFact(
                    counted(events.size, "event"),
                    crashBadge(crashes),
                    failing = true,
                ),
            Tool.WEB_TRAIL to ToolFact(counted(visits.size, "visit")),
            Tool.LINKS to ToolFact(counted(links.size, "link")),
            Tool.LAUNCH_STATS to ToolFact("Cold, warm, hot"),
            Tool.PERF to ToolFact("CPU, memory, frames", if (perfNew > 0) "$perfNew new" else null, failing = true),
            Tool.FLAGS to ToolFact("$flagsOn of ${registered.size} on"),
            Tool.PREFS to ToolFact("View and edit"),
            Tool.CONNECTIVITY to ToolFact("Reach a host"),
        ),
    )
}

/** Counts failures only, so breadcrumbs and suppressed errors never read as crashes. */
internal fun crashBadge(records: List<CrashRecord>): String? =
    records.count(Failures::isFailure).takeIf { it > 0 }?.let { counted(it, "crash", "crashes") }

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

    Callout(
        symbol = Symbol.Info,
        tone = ToneKind.Accent,
        title = "Show Bugeye in notifications",
        message = if (denied) {
            "Permission was declined. Open the app's notification settings to allow it."
        } else {
            "Allow notifications to keep a Bugeye shortcut in the shade."
        },
        footer = {
            BugeyeButton(
                label = if (denied) "Open settings" else "Allow",
                size = ButtonSize.Small,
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
        },
    )
}
