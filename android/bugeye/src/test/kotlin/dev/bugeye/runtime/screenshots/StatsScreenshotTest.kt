package dev.bugeye.runtime.screenshots

import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.startup.LaunchStatsScreen
import dev.bugeye.runtime.webview.WebTrailScreen
import org.junit.Test

internal class StatsScreenshotTest : ScreenshotTest() {

    @Test
    fun launchStatsOneLaunch() {
        ScreenshotData.launches(1).forEach(hub.launchStats::add)
        show("Launch stats") { LaunchStatsScreen() }
        capture("launch-stats-one")
    }

    @Test
    fun launchStatsManyLaunches() {
        ScreenshotData.launches(12).forEach(hub.launchStats::add)
        show("Launch stats") { LaunchStatsScreen() }
        capture("launch-stats-many")
    }

    @Test
    fun webViewHistory() {
        ScreenshotData.webVisits().forEach(hub.webTrail::open)
        BugeyeStorage.flush()
        show("WebView history") { WebTrailScreen(onSelect = {}) }
        capture("webview-history")
    }
}
