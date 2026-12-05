package dev.bugeye.flags

/**
 * A switch the host app registers through `Bugeye.registerFlags` and reads back through
 * `Bugeye.isEnabled`. [key] is the persisted identifier, so never change it once shipped.
 */
data class Flag(
    val key: String,
    val title: String,
    val description: String = "",
)
