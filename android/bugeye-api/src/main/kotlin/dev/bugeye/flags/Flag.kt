package dev.bugeye.flags

/**
 * A switch the host app registers through `Bugeye.registerFlags` and reads back through
 * `Bugeye.isEnabled`. [key] is the persisted identifier, so never change it once shipped.
 *
 * @property defaultEnabled The state until someone toggles the flag; also what `Bugeye.isEnabled`
 * returns in a build without the runtime.
 */
public data class Flag(
    val key: String,
    val title: String,
    val description: String = "",
    val defaultEnabled: Boolean = false,
)
