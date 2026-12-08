package dev.bugeye.tools

/** What a form's submit returns: a message, and an optional [body] that Bugeye shows (JSON pretty-printed). */
public class FormResult internal constructor(
    public val isError: Boolean,
    public val message: String?,
    public val body: String?,
) {
    override fun toString(): String = "FormResult(isError=$isError, message=$message, body=$body)"

    public companion object {
        /** A result in success style. */
        @JvmStatic
        @JvmOverloads
        public fun success(message: String? = null, body: String? = null): FormResult =
            FormResult(isError = false, message = message, body = body)

        /** A result in error style. */
        @JvmStatic
        @JvmOverloads
        public fun error(message: String, body: String? = null): FormResult =
            FormResult(isError = true, message = message, body = body)
    }
}
