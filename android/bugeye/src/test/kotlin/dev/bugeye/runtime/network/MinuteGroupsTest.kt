package dev.bugeye.runtime.network

import dev.bugeye.network.HttpExchange
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Test

internal class MinuteGroupsTest {

    private fun call(id: Long, at: Long) = HttpExchange(
        id = id, startedAtMillis = at, method = "GET", url = "https://x/feed", host = "x", path = "/feed",
        requestHeaders = emptyList(), requestBody = HttpExchange.BodyCapture.Absent, responseCode = 200,
        responseMessage = null, responseHeaders = emptyList(), responseBody = HttpExchange.BodyCapture.Absent,
        durationMillis = 5,
    )

    @Test
    fun callsGroupByTheirMinuteAndTheSameClockTimeADayEarlierStaysApart() {
        val minute = 1_796_377_260_000L
        val day = 86_400_000L
        val calls =
            listOf(call(4, minute + 59_000), call(3, minute + 1_000), call(2, minute - 1), call(1, minute - day))

        val groups = minuteGroups(calls)

        assertEquals(
            listOf(listOf(4L, 3L), listOf(2L), listOf(1L)),
            groups.map { (_, inMinute) ->
                inMinute.map { it.id }
            },
        )
        assertEquals(minuteFormat.format(Date(minute)), groups[0].first.label)
        assertEquals(groups[0].first.label, groups[2].first.label)
        assertEquals(3, groups.map { it.first.key }.toSet().size)
    }
}
