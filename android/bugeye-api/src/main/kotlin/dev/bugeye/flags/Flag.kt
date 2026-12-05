package dev.bugeye.flags

/**
 * A switch registered with `Bugeye.registerFlags`.
 * [key] is persisted, so never change it once shipped.
 */
public class Flag @JvmOverloads constructor(
    public val key: String,
    public val title: String,
    public val summary: String = "",
    public val defaultEnabled: Boolean = false,
) {

    override fun equals(other: Any?): Boolean =
        other is Flag && key == other.key && title == other.title && summary == other.summary &&
            defaultEnabled == other.defaultEnabled

    override fun hashCode(): Int = listOf(key, title, summary, defaultEnabled).hashCode()

    override fun toString(): String =
        "Flag(key=$key, title=$title, summary=$summary, defaultEnabled=$defaultEnabled)"
}
