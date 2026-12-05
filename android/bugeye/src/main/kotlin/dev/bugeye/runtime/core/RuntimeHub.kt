package dev.bugeye.runtime.core

import android.content.Context
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.crashes.CrashEntry
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.JsonValue
import dev.bugeye.runtime.startup.LaunchSample
import dev.bugeye.runtime.webview.WebVisit
import dev.bugeye.webview.NavigationPhase

/** A seam so the buffering can be tested without Android. */
internal interface RuntimeHub {
    fun start()
    fun applyConfig()
    fun open(context: Context?)
    fun close()
    fun recordExchange(exchange: HttpExchange)
    fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange)
    fun logEvent(entry: EventEntry)
    fun setGlobalProperties(properties: Map<String, JsonValue>)
    fun logCrash(entry: CrashEntry)
    fun recordLaunchSample(sample: LaunchSample)
    fun recordWebVisit(visit: WebVisit)
    fun recordWebStorage(key: String, value: String, owner: Any?)
    fun recordWebNavigation(url: String, phase: NavigationPhase, owner: Any?)
}
