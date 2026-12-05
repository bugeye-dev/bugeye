package dev.bugeye.crashes

/** What the app did with an error it passed to `Bugeye.logError`. */
public enum class ErrorOutcome {
    /** The app reported the error explicitly, for example to a crash-reporting SDK. */
    REPORTED,

    /** The app caught the error and swallowed it, so the process stayed alive. */
    SUPPRESSED,
}
