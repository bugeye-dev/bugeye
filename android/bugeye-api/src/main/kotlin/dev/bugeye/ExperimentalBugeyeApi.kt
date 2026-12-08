package dev.bugeye

/** Marks Bugeye API that may still change shape between releases. */
@RequiresOptIn(message = "This Bugeye API is experimental and may change.")
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
public annotation class ExperimentalBugeyeApi
