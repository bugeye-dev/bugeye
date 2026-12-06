package dev.bugeye.runtime.screenshots

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.bugeye.runtime.network.ExchangeDetailScreen
import dev.bugeye.runtime.network.TrafficListScreen
import org.junit.Before
import org.junit.Test

internal class NetworkScreenshotTest : ScreenshotTest() {

    @Before
    fun fillTraffic() {
        ScreenshotData.traffic().forEach(hub.traffic::add)
        hub.traffic.add(ScreenshotData.detailCall())
    }

    private fun list(fontScale: Float = 1f) {
        hub.traffic.clear()
        ScreenshotData.traffic().forEach(hub.traffic::add)
        show(null, fontScale) { TrafficListScreen(onBack = {}, onSelect = {}) }
    }

    private fun detail(fontScale: Float = 1f) =
        show(null, fontScale) { ExchangeDetailScreen(exchangeId = 20, onBack = {}, onMockThisCall = {}) }

    @Test
    fun networkList() {
        list()
        capture("network-list")
    }

    @Test
    fun networkListFont1_3() {
        list(1.3f)
        capture("network-list", 1.3f)
    }

    @Test
    fun networkListFont2_0() {
        list(2f)
        capture("network-list", 2f)
    }

    @Test
    fun networkListDark() {
        useDark()
        list()
        capture("network-list")
    }

    @Test
    fun callDetailResponseDark() {
        useDark()
        detail()
        capture("call-detail-response")
    }

    @Test
    fun callDetailResponse() {
        detail()
        capture("call-detail-response")
    }

    @Test
    fun callDetailOverview() {
        detail()
        rule.onNodeWithText("Overview").performClick()
        capture("call-detail-overview")
    }

    @Test
    fun callDetailRequest() {
        detail()
        rule.onNodeWithText("Request").performClick()
        capture("call-detail-request")
    }

    @Test
    fun callDetailRequestBody() {
        detail()
        rule.onNodeWithText("Request").performClick()
        scrollToEnd()
        capture("call-detail-request-body")
    }

    @Test
    fun callDetailResponseFormatted() {
        detail()
        scrollToEnd()
        capture("call-detail-response-formatted")
    }

    @Test
    fun callDetailResponseRaw() {
        detail()
        rule.onNodeWithText("Raw").performClick()
        scrollToEnd()
        capture("call-detail-response-raw")
    }

    @Test
    fun callDetailFont1_3() {
        detail(1.3f)
        capture("call-detail-request", 1.3f)
    }

    @Test
    fun callDetailFont2_0() {
        detail(2f)
        capture("call-detail-request", 2f)
    }
}
