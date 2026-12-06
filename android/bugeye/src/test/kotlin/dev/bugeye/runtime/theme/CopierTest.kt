package dev.bugeye.runtime.theme

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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

    @Test
    fun checkRevertsAfterTheHold() = runBlocking {
        val copier = copier(hold = 40)
        copier("URL", "a")
        delay(300)
        assertNull(copier.copied)
    }

    @Test
    fun aSecondCopyRestartsTheHoldAndMovesTheCheck() = runBlocking {
        val copier = copier(hold = 400)
        copier("URL", "a")
        delay(250)
        copier("cURL", "b")
        delay(250)
        assertEquals("cURL", copier.copied)
    }

    @Test
    fun holdIsOnePointTwoSeconds() {
        assertEquals(1200L, BugeyeMotion.COPIED_HOLD_MS)
    }
}
