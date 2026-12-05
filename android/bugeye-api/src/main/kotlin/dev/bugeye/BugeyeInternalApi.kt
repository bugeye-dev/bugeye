package dev.bugeye

/** For Bugeye's own modules. Public for other artifacts, with no compatibility promise. */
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
