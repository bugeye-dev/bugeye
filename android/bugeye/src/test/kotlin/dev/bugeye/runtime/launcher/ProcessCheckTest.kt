package dev.bugeye.runtime.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessCheckTest {

    @Test
    fun theProcessNamedAfterThePackageIsMain() {
        assertTrue(ProcessCheck.isMainProcess("com.example.app", "com.example.app"))
    }

    @Test
    fun colonAndOtherNamedProcessesAreNot() {
        assertFalse(ProcessCheck.isMainProcess("com.example.app:push", "com.example.app"))
        assertFalse(ProcessCheck.isMainProcess("com.example.app.remote", "com.example.app"))
        assertFalse(ProcessCheck.isMainProcess("com.example", "com.example.app"))
    }

    @Test
    fun anUnknownProcessNameIsNotMain() {
        assertFalse(ProcessCheck.isMainProcess(null, "com.example.app"))
        assertFalse(ProcessCheck.isMainProcess("", "com.example.app"))
    }
}
