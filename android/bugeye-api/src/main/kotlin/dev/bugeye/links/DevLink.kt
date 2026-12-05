package dev.bugeye.links

/**
 * One entry in the link launcher. [uri] is opened as an `ACTION_VIEW` intent, so it can be a
 * deep link, an https URL or any scheme the host app handles.
 */
public data class DevLink(
    val label: String,
    val uri: String,
)
