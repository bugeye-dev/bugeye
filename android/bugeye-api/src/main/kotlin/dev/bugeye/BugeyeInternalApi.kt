package dev.bugeye

/**
 * Marks declarations that exist for Bugeye's own modules and integrations. They are public only
 * so other artifacts can reach them, carry no compatibility promise, and are not meant to be
 * called from application code.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "This is internal to Bugeye and may change or disappear without notice.",
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.TYPEALIAS,
)
public annotation class BugeyeInternalApi
