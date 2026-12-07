package dev.bugeye.okhttp

import java.lang.reflect.Method
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Request
import okhttp3.Response

internal class FollowUp(val response: Response, val next: Request)

/** Keeps the responses OkHttp follows up, so a chain that ends in an error still has its hops. */
internal class FollowUpListener private constructor() : EventListener() {
    private val followed = ArrayList<FollowUp>()

    @Volatile private var listening = true

    // Overrides EventListener.followUpDecision from OkHttp 5; we compile against 4, which lacks it.
    @Suppress("unused")
    fun followUpDecision(call: Call, networkResponse: Response, nextRequest: Request?) {
        if (!listening || nextRequest == null) return
        synchronized(followed) { followed += FollowUp(networkResponse, nextRequest) }
    }

    fun followed(): List<FollowUp> = synchronized(followed) { followed.toList() }

    fun stop() {
        listening = false
    }

    companion object {
        // Call.addEventListener arrived in OkHttp 5.4.
        private val addEventListener: Method? by lazy {
            runCatching { Call::class.java.getMethod("addEventListener", EventListener::class.java) }.getOrNull()
        }

        fun attachTo(call: Call): FollowUpListener? {
            val add = addEventListener ?: return null
            val listener = FollowUpListener()
            return listener.takeIf { runCatching { add.invoke(call, listener) }.isSuccess }
        }
    }
}
