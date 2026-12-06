package dev.bugeye.runtime.core

import java.util.Locale

/** "418 ms" under a second, "1.24 s" from there on. */
internal fun formatDuration(millis: Long): String =
    if (millis < 1_000) "$millis ms" else String.format(Locale.US, "%.2f s", millis / 1_000.0)
