package dev.bugeye.startup

import dev.bugeye.BugeyeInternalApi

/** What a [LaunchSample] measures. */
public enum class LaunchMetric {
    COLD_START,
    WARM_START,
    HOT_START,
    PRIMARY_CONTENT,
    SECONDARY_CONTENT,
}

/** One measured app-launch sample. */
public data class LaunchSample @BugeyeInternalApi constructor(
    val metric: LaunchMetric,
    val durationMillis: Long,
    val timestampMillis: Long,
)
