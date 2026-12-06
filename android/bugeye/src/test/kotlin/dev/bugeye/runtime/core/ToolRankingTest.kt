package dev.bugeye.runtime.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ToolRankingTest {

    private fun counts(vararg pairs: Pair<Tool, Int>): Map<Tool, Int> = Tool.entries.associateWith { 0 } + pairs

    @Test
    fun defaultsUntilTwentyOpens() {
        val c = counts(Tool.FLAGS to 19)
        assertEquals(ToolRanking.defaultTiles, ToolRanking.rank(c, null))
        assertEquals(listOf(Tool.NETWORK, Tool.MOCKS, Tool.ACTIVITY, Tool.PREFS), ToolRanking.defaultTiles)
    }

    @Test
    fun mostOpenedTakeOverAtTheThreshold() {
        val c = counts(Tool.FLAGS to 8, Tool.LINKS to 6, Tool.NETWORK to 4, Tool.PERF to 2)
        assertEquals(listOf(Tool.FLAGS, Tool.LINKS, Tool.NETWORK, Tool.PERF), ToolRanking.rank(c, null))
    }

    @Test
    fun tiesFollowTheDefaultOrder() {
        val c = counts(Tool.PREFS to 5, Tool.FLAGS to 5, Tool.LINKS to 5, Tool.SHARE to 5)
        assertEquals(listOf(Tool.LINKS, Tool.FLAGS, Tool.PREFS, Tool.SHARE), ToolRanking.rank(c, null))
    }

    @Test
    fun challengerBelowTwentyPercentStaysOut() {
        val previous = listOf(Tool.FLAGS, Tool.LINKS, Tool.NETWORK, Tool.PERF)
        // The weakest tile has 10 opens; 11 is only 10 % ahead.
        val c = counts(Tool.FLAGS to 30, Tool.LINKS to 20, Tool.NETWORK to 15, Tool.PERF to 10, Tool.MOCKS to 11)
        assertEquals(previous, ToolRanking.rank(c, previous))
    }

    @Test
    fun challengerTwentyPercentAheadTakesTheWeakestSlot() {
        val previous = listOf(Tool.FLAGS, Tool.LINKS, Tool.NETWORK, Tool.PERF)
        val c = counts(Tool.FLAGS to 30, Tool.LINKS to 20, Tool.NETWORK to 15, Tool.PERF to 10, Tool.MOCKS to 12)
        assertEquals(listOf(Tool.FLAGS, Tool.LINKS, Tool.NETWORK, Tool.MOCKS), ToolRanking.rank(c, previous))
    }

    @Test
    fun otherToolsFollowInDefaultOrder() {
        val more = ToolRanking.more(listOf(Tool.FLAGS, Tool.LINKS, Tool.NETWORK, Tool.PERF))
        assertEquals(
            listOf(
                Tool.MOCKS,
                Tool.ACTIVITY,
                Tool.WEB_TRAIL,
                Tool.LAUNCH_STATS,
                Tool.PREFS,
                Tool.CONNECTIVITY,
                Tool.SHARE,
            ),
            more,
        )
    }

    @Test
    fun usageIsSavedAndRankedOnlyWhenAsked() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("bugeye_ui", Context.MODE_PRIVATE).edit().clear().commit()
        val usage = ToolUsage(context)
        repeat(19) { usage.recordOpen(Tool.FLAGS) }
        assertEquals(ToolRanking.defaultTiles, usage.rankOnOpen())
        usage.recordOpen(Tool.FLAGS)
        // Not re-ranked yet: nothing asked, so the saved state is unchanged until the next open.
        assertEquals(20, ToolUsage(context).counts().getValue(Tool.FLAGS))
        assertEquals(Tool.FLAGS, ToolUsage(context).rankOnOpen().first())
    }
}
