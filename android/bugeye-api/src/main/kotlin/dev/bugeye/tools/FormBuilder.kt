package dev.bugeye.tools

import dev.bugeye.BugeyeInternalApi

/** Collects a form's fields, in order, and its submit handler. Keys follow the id rule and are unique. */
public class FormBuilder internal constructor() {
    internal val fields = mutableListOf<FormField>()
    internal var submit: FormSubmit? = null

    /** Free text, sent as typed. */
    @JvmOverloads
    public fun text(
        key: String,
        label: String,
        placeholder: String? = null,
        required: Boolean = false,
        default: String? = null,
        multiline: Boolean = false,
    ) {
        fields += FormField(FormField.Kind.TEXT, key, label, placeholder, required, default, multiline)
    }

    /** A decimal such as `-12` or `3.5`. */
    @JvmOverloads
    public fun number(key: String, label: String, required: Boolean = false, default: String? = null) {
        fields += FormField(FormField.Kind.NUMBER, key, label, required = required, default = default)
    }

    /** One of [options]; [default] is the first option when null. */
    @JvmOverloads
    public fun choice(key: String, label: String, options: List<String>, default: String? = null) {
        fields += FormField(FormField.Kind.CHOICE, key, label, default = default, options = options.toList())
    }

    /** Sent as `true` or `false`. */
    @JvmOverloads
    public fun toggle(key: String, label: String, default: Boolean = false) {
        fields += FormField(FormField.Kind.TOGGLE, key, label, default = default.toString())
    }

    /** Sent as `yyyy-MM-dd`. */
    @JvmOverloads
    public fun date(key: String, label: String, required: Boolean = false, default: String? = null) {
        fields += FormField(FormField.Kind.DATE, key, label, required = required, default = default)
    }

    /** Sent as ISO 8601 with the device's offset, such as `2026-12-10T18:30:00+05:30`. */
    @JvmOverloads
    public fun dateTime(key: String, label: String, required: Boolean = false, default: String? = null) {
        fields += FormField(FormField.Kind.DATE_TIME, key, label, required = required, default = default)
    }

    /** Runs off the main thread once the fields pass validation. */
    public fun onSubmit(submit: FormSubmit) {
        this.submit = submit
    }
}

/** One field of a form, as the runtime reads it. */
@BugeyeInternalApi
public class FormField(
    public val kind: Kind,
    public val key: String,
    public val label: String,
    public val placeholder: String? = null,
    public val required: Boolean = false,
    public val default: String? = null,
    public val multiline: Boolean = false,
    public val options: List<String> = emptyList(),
) {
    @BugeyeInternalApi
    public enum class Kind { TEXT, NUMBER, CHOICE, TOGGLE, DATE, DATE_TIME }
}
