package dev.bugeye

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BugeyeConfigTest {

    @Test
    fun anEmptyBuilderGivesTheDefaults() {
        val config = BugeyeConfig.Builder().build()
        assertNull(config.accent)
        assertNull(config.badgeText)
        assertTrue(config.captureUncaughtExceptions)
        assertTrue(config.showNotification)
        assertTrue(config.addAppShortcut)
        assertTrue(config.openOnShake)
        assertTrue(config.showBubble)
        assertTrue(config.probeHosts.isEmpty())
        assertEquals(BugeyeAppearance.Light, config.appearance)
        assertFalse(config.aiBridge)
    }

    @Test
    fun aiBridgeIsPartOfEquality() {
        val on = BugeyeConfig.Builder().aiBridge(true).build()
        assertTrue(on.aiBridge)
        assertNotEquals(on, BugeyeConfig.Builder().build())
        assertTrue("aiBridge=true" in on.toString())
    }

    @Test
    fun appearanceIsPartOfEquality() {
        val auto = BugeyeConfig.Builder().appearance(BugeyeAppearance.Auto).build()
        assertEquals(BugeyeAppearance.Auto, auto.appearance)
        assertNotEquals(auto, BugeyeConfig.Builder().build())
        assertTrue("appearance=Auto" in auto.toString())
    }

    @Test
    fun probeHostsAreCopiedWhenBuilt() {
        val hosts = mutableListOf("example.test")
        val config = BugeyeConfig.Builder().probeHosts(hosts).build()
        hosts.add("other.test")
        assertEquals(listOf("example.test"), config.probeHosts)
    }

    @Test
    fun equalSettingsMakeEqualConfigs() {
        fun make() = BugeyeConfig.Builder().accent(0xFF112233.toInt()).badgeText("QA").showBubble(false).build()
        assertEquals(make(), make())
        assertEquals(make().hashCode(), make().hashCode())
        assertNotEquals(make(), BugeyeConfig.Builder().build())
    }

    @Test
    fun toStringNamesEachSetting() {
        val text = BugeyeConfig.Builder().badgeText("QA").build().toString()
        assertTrue(text, "badgeText=QA" in text)
    }
}
