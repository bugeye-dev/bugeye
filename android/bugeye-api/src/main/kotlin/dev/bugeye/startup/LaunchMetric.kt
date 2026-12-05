package dev.bugeye.startup

import dev.bugeye.BugeyeInternalApi

/** What a launch sample measures. */
@BugeyeInternalApi
public enum class LaunchMetric {
    COLD_START,
    WARM_START,
    HOT_START,
    PRIMARY_CONTENT,
    SECONDARY_CONTENT,
}
