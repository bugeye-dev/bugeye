package dev.bugeye.sample

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmokeTest {

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun waitFor(text: String) =
        assertNotNull("'$text' never showed up", device.wait(Until.findObject(By.text(text)), TIMEOUT))

    @Test
    fun opensNetworkListAndAnExchange() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        context.startActivity(
            context.packageManager.getLaunchIntentForPackage(context.packageName)!!
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        waitFor("Bugeye sample")

        device.findObject(By.text("Fire request")).click()
        device.findObject(By.text("Open Bugeye")).click()

        waitFor("Network")
        device.findObject(By.text("Network")).click()

        waitFor("All calls")
        device.wait(Until.findObject(By.text("/get")), TIMEOUT)?.click()
        waitFor("Summary")

        device.pressBack()
        waitFor("All calls")
        device.pressBack()
        waitFor("Network")
    }

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
