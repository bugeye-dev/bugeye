package dev.bugeye.runtime.tools

import dev.bugeye.tools.FormField
import dev.bugeye.tools.FormTool
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/** A form's values as text, by key, and the rules the spec gives them. */
internal object FormValues {

    /** Defaults, then [previous] values still valid for the fields, then [prefill], which wins. */
    fun initial(form: FormTool, prefill: Map<String, String>? = null, previous: Map<String, String>? = null) =
        form.fields.associate { field ->
            val default = when (field.kind) {
                FormField.Kind.CHOICE -> field.default?.takeIf { it in field.options } ?: field.options.first()
                FormField.Kind.TOGGLE -> if (field.default == "true") "true" else "false"
                else -> field.default.orEmpty()
            }
            val kept = previous?.get(field.key)?.takeIf { accepts(field, it) }
            val filled = prefill?.get(field.key)?.takeIf { accepts(field, it) }
            field.key to (filled ?: kept ?: default)
        }

    // A choice or a toggle can only hold one of its values; text kinds take any text and are checked on submit.
    private fun accepts(field: FormField, value: String): Boolean = when (field.kind) {
        FormField.Kind.CHOICE -> value in field.options
        FormField.Kind.TOGGLE -> value == "true" || value == "false"
        else -> true
    }

    /** Field key to the problem that stops submit; empty when the form can go. */
    fun errors(form: FormTool, values: Map<String, String>): Map<String, String> = buildMap {
        for (field in form.fields) {
            val value = values[field.key].orEmpty()
            when {
                field.required && value.isBlank() -> put(field.key, "Required")

                field.kind == FormField.Kind.NUMBER && value.isNotBlank() && !isNumber(value) ->
                    put(field.key, "Not a number")
            }
        }
    }

    /** What submit receives: every key, an empty optional field as "". */
    fun submitted(form: FormTool, values: Map<String, String>): Map<String, String> = form.fields.associate { field ->
        val value = values[field.key].orEmpty()
        field.key to if (field.kind == FormField.Kind.NUMBER) value.trim() else value
    }

    fun isNumber(text: String): Boolean = text.trim().toBigDecimalOrNull() != null

    /** `yyyy-MM-dd`, with [month] counted from 1. */
    fun date(year: Int, month: Int, day: Int): String = String.format(Locale.US, "%04d-%02d-%02d", year, month, day)

    /** ISO 8601 local time with [zone]'s offset at that instant, such as `2026-12-10T18:30:00+05:30`. */
    fun dateTime(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        zone: TimeZone = TimeZone.getDefault(),
    ): String {
        val calendar = Calendar.getInstance(zone, Locale.US).apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
        }
        val offsetMinutes = zone.getOffset(calendar.timeInMillis) / 60_000
        val sign = if (offsetMinutes < 0) '-' else '+'
        val offset = String.format(Locale.US, "%c%02d:%02d", sign, abs(offsetMinutes) / 60, abs(offsetMinutes) % 60)
        return date(year, month, day) + String.format(Locale.US, "T%02d:%02d:00", hour, minute) + offset
    }

    /**
     * A `date` or `dateTime` value as a moment on [zone]'s clock, for display and the pickers; null when
     * unreadable. A value without an offset is read as [zone]'s own time.
     */
    fun local(value: String, zone: TimeZone = TimeZone.getDefault()): Calendar? {
        val match = MOMENT.matchEntire(value.trim()) ?: return null
        val number = { group: Int -> match.groupValues[group].ifEmpty { "0" }.toInt() }
        val offset = match.groupValues[7]
        val written = when {
            offset.isEmpty() -> zone
            offset == "Z" -> TimeZone.getTimeZone("UTC")
            else -> TimeZone.getTimeZone("GMT$offset")
        }
        val moment = Calendar.getInstance(written, Locale.US).apply {
            isLenient = false
            clear()
            set(number(1), number(2) - 1, number(3), number(4), number(5), number(6))
        }
        val millis = runCatching { moment.timeInMillis }.getOrNull() ?: return null
        return Calendar.getInstance(zone, Locale.US).apply { timeInMillis = millis }
    }

    /** [value] in a [pattern] such as `EEE, d MMM yyyy, h:mm a`; null when unreadable. */
    fun readable(
        value: String,
        pattern: String,
        locale: Locale = Locale.getDefault(),
        zone: TimeZone = TimeZone.getDefault(),
    ): String? {
        val moment = local(value, zone) ?: return null
        return SimpleDateFormat(pattern, locale).apply { timeZone = zone }.format(moment.time)
    }

    private val MOMENT =
        Regex("""(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.\d+)?)?(Z|[+-]\d{2}:?\d{2})?)?""")
}
