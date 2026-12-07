package dev.bugeye.runtime.screenshots

import dev.bugeye.runtime.core.AppIdentity
import dev.bugeye.runtime.core.HubScreen
import org.junit.Test

internal class HubScreenshotTest : ScreenshotTest() {

    private val identity = AppIdentity(name = "Fernway", version = "3.8.1 (412)", buildType = "Debug")

    @Test
    fun hub() {
        show(title = null) { HubScreen(identity) }
        capture("hub")
    }

    @Test
    fun hubWithFailures() {
        ScreenshotData.traffic().forEach(hub.traffic::add)
        ScreenshotData.crashes().forEach { hub.crashLog.record(it) }
        ScreenshotData.rules().forEach(hub.mockBook::upsert)
        show(title = null) { HubScreen(identity) }
        capture("hub-failures")
    }

    @Test
    fun hubDark() {
        useDark()
        show(title = null) { HubScreen(identity) }
        capture("hub")
    }
}
