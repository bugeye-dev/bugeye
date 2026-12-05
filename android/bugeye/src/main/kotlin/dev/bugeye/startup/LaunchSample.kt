package dev.bugeye.startup

/** What a [LaunchSample] measures. */
enum class LaunchMetric {
    COLD_START,
    WARM_START,
    HOT_START,
    PRIMARY_CONTENT,
    SECONDARY_CONTENT,
}

/** One measured app-launch sample. */
data class LaunchSample(
    val metric: LaunchMetric,
    val durationMillis: Long,
    val timestampMillis: Long,
)
