package dev.bugeye.flags

/**
 * A switch the host registers with `Bugeye.registerFlags` and reads with `Bugeye.isEnabled`.
 *
 * [key] is the persisted identifier, so never change it once shipped. [defaultEnabled] is the state
 * until someone toggles the flag, and what `isEnabled` returns in a build without the runtime.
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
