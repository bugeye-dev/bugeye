package dev.bugeye.runtime.theme

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class CopierTest {

    private val written = mutableListOf<String>()
    private var confirms = 0

    private fun copier(hold: Long) =
        Copier(CoroutineScope(Dispatchers.Default), { written += it }, { confirms++ }, holdMillis = hold)

    @Test
    fun copyWritesOnceAndConfirms() {
        val copier = copier(hold = 5_000)
        copier("URL", "https://x")
        assertEquals(listOf("https://x"), written)
        assertEquals(1, confirms)
        assertEquals("URL", copier.copied)
    }

    // Virtual time, so a slow machine can't run the hold out before the check.
    private fun TestScope.timedCopier(hold: Long) = Copier(this, { written += it }, { confirms++ }, holdMillis = hold)

    @Test
    fun checkRevertsAfterTheHold() = runTest {
        val copier = timedCopier(hold = 400)
        copier("URL", "a")
        advanceTimeBy(399)
        assertEquals("URL", copier.copied)
        advanceTimeBy(1)
        runCurrent()
        assertNull(copier.copied)
    }

    @Test
    fun aSecondCopyRestartsTheHoldAndMovesTheCheck() = runTest {
        val copier = timedCopier(hold = 400)
        copier("URL", "a")
        advanceTimeBy(250)
        copier("cURL", "b")
        advanceTimeBy(250)
        assertEquals("cURL", copier.copied)
        advanceTimeBy(150)
        runCurrent()
        assertNull(copier.copied)
    }

    @Test
    fun holdIsOnePointTwoSeconds() {
        assertEquals(1200L, BugeyeMotion.COPIED_HOLD_MS)
    }
}
