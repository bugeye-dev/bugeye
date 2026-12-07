package dev.bugeye.runtime.screenshots

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.bugeye.runtime.network.ExchangeDetailScreen
import dev.bugeye.runtime.network.TrafficListScreen
import org.junit.Before
import org.junit.Test

internal class NetworkScreenshotTest : ScreenshotTest() {

    @Before
    fun fillTraffic() {
        ScreenshotData.traffic().forEach(hub.traffic::add)
        hub.traffic.add(ScreenshotData.detailCall())
        hub.traffic.add(ScreenshotData.nestedCall())
        hub.traffic.add(ScreenshotData.invalidCall())
        hub.traffic.add(ScreenshotData.longHeadersCall())
    }

    private fun list(fontScale: Float = 1f) {
        hub.traffic.clear()
        ScreenshotData.traffic().forEach(hub.traffic::add)
        show(null, fontScale) { TrafficListScreen(onBack = {}, onSelect = {}) }
    }

    private fun detail(fontScale: Float = 1f, id: Long = 20) =
        show(null, fontScale) { ExchangeDetailScreen(exchangeId = id, onBack = {}, onMockThisCall = {}) }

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
    fun callDetailLongHeaders() {
        detail(LONG_HEADERS_SCALE, id = 23)
        scrollToEnd()
        capture("call-detail-long-headers", LONG_HEADERS_SCALE)
    }

    @Test
    fun callDetailLongHeadersDark() {
        useDark()
        detail(LONG_HEADERS_SCALE, id = 23)
        scrollToEnd()
        capture("call-detail-long-headers", LONG_HEADERS_SCALE)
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
    fun bodyNested() {
        detail(id = 21)
        capture("body-nested")
    }

    @Test
    fun bodyNestedDark() {
        useDark()
        detail(id = 21)
        capture("body-nested")
    }

    private fun searchBody(query: String) {
        detail(id = 21)
        rule.onNode(hasSetTextAction()).performTextInput(query)
        rule.waitUntil(5_000) { rule.onAllNodesWithText(" of ", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Next match").performClick()
    }

    @Test
    fun bodySearch() {
        searchBody("id")
        capture("body-search")
    }

    @Test
    fun bodySearchDark() {
        useDark()
        searchBody("id")
        capture("body-search")
    }

    @Test
    fun bodyInvalid() {
        detail(id = 22)
        capture("body-invalid")
    }

    @Test
    fun bodyInvalidDark() {
        useDark()
        detail(id = 22)
        capture("body-invalid")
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

    private companion object {
        // Large text, so short names keep the key column and long ones sit above their values.
        const val LONG_HEADERS_SCALE = 2f
    }
}
