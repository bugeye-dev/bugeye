package dev.bugeye.runtime.screenshots

import dev.bugeye.runtime.connectivity.ConnectivityContent
import dev.bugeye.runtime.connectivity.ProbeState
import org.junit.Test

internal class ConnectivityScreenshotTest : ScreenshotTest() {

    private val hosts = listOf("api.shopfront.example")

    private fun screen(state: ProbeState, target: String = "api.shopfront.example") = show("Connectivity") {
        ConnectivityContent(
            state = state,
            network = ScreenshotData.network(),
            hosts = hosts,
            target = target,
            onTargetChange = {},
            attemptChoice = 1,
            onAttemptChoice = {},
            environment = emptyList(),
            onRun = {},
            onCancel = {},
        )
    }

    @Test
    fun beforeARun() {
        screen(ProbeState())
        capture("connectivity-idle")
    }

    @Test
    fun groupedFailures() {
        screen(ScreenshotData.probeFailures())
        capture("connectivity-failures-summary")
    }

    @Test
    fun groupedFailureAttempts() {
        screen(ScreenshotData.probeFailures())
        scrollToEnd()
        capture("connectivity-failures-attempts")
    }

    @Test
    fun staleResults() {
        screen(ScreenshotData.probeClean(), target = "cdn.shopfront.example")
        capture("connectivity-stale")
    }
}
