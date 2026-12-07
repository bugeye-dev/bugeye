package dev.bugeye.mocking

import dev.bugeye.BugeyeInternalApi

/** What an HTTP client accepts as a header, so a mock never hands it something it throws on. */
@BugeyeInternalApi
public object MockHeaderRules {
    /** True for a non-empty name of visible ASCII with no space. */
    public fun isValidName(name: String): Boolean = name.isNotEmpty() && name.all { it in '!'..'~' }

    /** True for a value of printable ASCII and tabs, with no line breaks. */
    public fun isValidValue(value: String): Boolean = value.all { it == '\t' || it in ' '..'~' }

    /** True when both parts pass. */
    public fun isValid(name: String, value: String): Boolean = isValidName(name) && isValidValue(value)
}
