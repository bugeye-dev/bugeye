package dev.bugeye.runtime.startup

import dev.bugeye.startup.LaunchMetric

internal data class LaunchSample(
    val metric: LaunchMetric,
    val durationMillis: Long,
    val timestampMillis: Long,
)
