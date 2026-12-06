package dev.bugeye.runtime.webview

import org.junit.Assert.assertEquals
import org.junit.Test

class WebSessionDisplayTest {

    private fun session(vararg phases: WebPhase) = WebSession(
        title = "t",
        requestedUrl = "https://x.test/",
        loadedUrl = "https://x.test/",
        navigations = phases.map { WebSession.Navigation("https://x.test/", it) },
    )

    @Test
    fun commitLandingAfterFinishIsShownBeforeIt() {
        val s = session(WebPhase.STARTED, WebPhase.HISTORY_UPDATED, WebPhase.FINISHED, WebPhase.COMMITTED)
        assertEquals(
            listOf(WebPhase.STARTED, WebPhase.COMMITTED, WebPhase.HISTORY_UPDATED, WebPhase.FINISHED),
            s.navigationsForDisplay().map { it.phase },
        )
    }

    @Test
    fun historyArrivingBeforeCommitIsShownAfterIt() {
        val s = session(WebPhase.STARTED, WebPhase.HISTORY_UPDATED, WebPhase.COMMITTED, WebPhase.FINISHED)
        assertEquals(
            listOf(WebPhase.STARTED, WebPhase.COMMITTED, WebPhase.HISTORY_UPDATED, WebPhase.FINISHED),
            s.navigationsForDisplay().map { it.phase },
        )
    }

    @Test
    fun redirectsStayWhereTheyArrived() {
        val s = session(WebPhase.STARTED, WebPhase.REDIRECTED, WebPhase.HISTORY_UPDATED, WebPhase.COMMITTED)
        assertEquals(
            listOf(WebPhase.STARTED, WebPhase.REDIRECTED, WebPhase.COMMITTED, WebPhase.HISTORY_UPDATED),
            s.navigationsForDisplay().map { it.phase },
        )
    }

    @Test
    fun eachLoadIsOrderedOnItsOwn() {
        val s = session(
            WebPhase.STARTED,
            WebPhase.FINISHED,
            WebPhase.COMMITTED,
            WebPhase.STARTED,
            WebPhase.COMMITTED,
            WebPhase.FINISHED,
        )
        assertEquals(
            listOf(
                WebPhase.STARTED,
                WebPhase.COMMITTED,
                WebPhase.FINISHED,
                WebPhase.STARTED,
                WebPhase.COMMITTED,
                WebPhase.FINISHED,
            ),
            s.navigationsForDisplay().map { it.phase },
        )
    }

    @Test
    fun onlyStartsCountAsPageLoads() {
        assertEquals(
            1,
            session(WebPhase.STARTED, WebPhase.HISTORY_UPDATED, WebPhase.COMMITTED, WebPhase.FINISHED).pageLoads,
        )
    }
}
