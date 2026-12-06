package dev.bugeye.runtime.screenshots

import dev.bugeye.runtime.crashes.CrashDetailScreen
import dev.bugeye.runtime.crashes.CrashesList
import dev.bugeye.runtime.events.EventDetailScreen
import dev.bugeye.runtime.events.EventsList
import dev.bugeye.runtime.persist.BugeyeStorage
import org.junit.Test

internal class ActivityScreenshotTest : ScreenshotTest() {

    @Test
    fun events() {
        ScreenshotData.events().forEach(hub.eventLog::add)
        hub.globalProperties.set(ScreenshotData.globalProperties())
        show("Activity") { EventsList(onSelect = {}, onOpenGlobalProperties = {}) }
        capture("events")
    }

    @Test
    fun eventDetail() {
        ScreenshotData.events().forEach(hub.eventLog::add)
        show("Event") { EventDetailScreen(3) }
        capture("event-detail")
    }

    @Test
    fun crashes() {
        ScreenshotData.crashes().forEach { hub.crashLog.record(it) }
        BugeyeStorage.flush()
        show("Activity") { CrashesList(onSelect = {}) }
        capture("crashes")
    }

    @Test
    fun crashDetail() {
        ScreenshotData.crashes().forEach { hub.crashLog.record(it) }
        BugeyeStorage.flush()
        show("Crash") { CrashDetailScreen("00000001-0000-4000-8000-000000000001") }
        capture("crash-detail")
    }
}
