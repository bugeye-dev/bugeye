package dev.bugeye.runtime.core

import android.content.Context
import dev.bugeye.crashes.CrashEntry
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.JsonValue
import dev.bugeye.network.HttpExchange
import dev.bugeye.startup.LaunchSample
import dev.bugeye.webview.WebVisit

/**
 * What [DefaultRuntime] needs from the hub: the calls it buffers until the hub exists, plus the
 * start and configuration hooks. A seam so the buffering can be tested without Android.
 */
internal interface RuntimeHub {
    fun start()
    fun applyConfig()
    fun open(context: Context?)
    fun recordExchange(exchange: HttpExchange)
    fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange)
    fun logEvent(entry: EventEntry)
    fun setGlobalProperties(properties: Map<String, JsonValue>)
    fun logCrash(entry: CrashEntry)
    fun recordLaunchSample(sample: LaunchSample)
    fun recordWebVisit(visit: WebVisit)
    fun recordWebStorage(key: String, value: String)
    fun recordWebNavigation(url: String, phase: WebVisit.Phase)
}
