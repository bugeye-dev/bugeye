package dev.bugeye.webview

import android.webkit.WebViewClient
import java.lang.reflect.Modifier
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingWebViewClientTest {

    @Test
    fun everyOverridablePlatformMethodIsForwarded() {
        val overridable = WebViewClient::class.java.declaredMethods.filter {
            val modifiers = it.modifiers
            (Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers)) &&
                !Modifier.isStatic(modifiers) && !Modifier.isFinal(modifiers) && !it.isSynthetic
        }
        assertTrue("WebViewClient exposes no overridable methods?", overridable.isNotEmpty())

        val missing = overridable.filter {
            runCatching {
                TrackingWebViewClient::class.java.getDeclaredMethod(it.name, *it.parameterTypes)
            }.isFailure
        }
        assertTrue(
            "TrackingWebViewClient does not forward: " +
                missing.joinToString { "${it.name}(${it.parameterTypes.joinToString { p -> p.simpleName }})" },
            missing.isEmpty(),
        )
    }
}
