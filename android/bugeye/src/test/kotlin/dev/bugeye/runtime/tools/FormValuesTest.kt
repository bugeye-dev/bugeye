package dev.bugeye.runtime.tools

import dev.bugeye.tools.FormField
import dev.bugeye.tools.FormField.Kind
import dev.bugeye.tools.FormResult
import dev.bugeye.tools.FormTool
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormValuesTest {

    private val form = FormTool(
        "reschedule",
        "Reschedule order",
        "Orders",
        "Submit",
        listOf(
            FormField(Kind.TEXT, "orderId", "Order ID", required = true),
            FormField(Kind.TEXT, "reason", "Reason", default = "Customer asked"),
            FormField(Kind.NUMBER, "days", "Days"),
            FormField(Kind.CHOICE, "type", "Type", options = listOf("A", "B")),
            FormField(Kind.CHOICE, "slot", "Slot", default = "pm", options = listOf("am", "pm")),
            FormField(Kind.TOGGLE, "notify", "Notify", default = "false"),
            FormField(Kind.DATE, "on", "On"),
            FormField(Kind.DATE_TIME, "at", "At", required = true),
        ),
        submit = { FormResult.success() },
    )

    @Test
    fun defaultsFillEveryKey() {
        assertEquals(
            mapOf(
                "orderId" to "",
                "reason" to "Customer asked",
                "days" to "",
                "type" to "A",
                "slot" to "pm",
                "notify" to "false",
                "on" to "",
                "at" to "",
            ),
            FormValues.initial(form),
        )
    }

    @Test
    fun aChoiceDefaultThatIsNoOptionFallsBackToTheFirst() {
        val odd =
            FormTool(
                "f",
                "F",
                "App",
                "Submit",
                listOf(FormField(Kind.CHOICE, "c", "C", default = "z", options = listOf("x", "y"))),
                null,
            )
        assertEquals("x", FormValues.initial(odd)["c"])
    }

    @Test
    fun prefilledKeysOverrideDefaultsAndUnknownOrInvalidOnesAreIgnored() {
        val values = FormValues.initial(
            form,
            prefill = mapOf("orderId" to "42", "slot" to "am", "type" to "C", "notify" to "yes", "nope" to "1"),
        )
        assertEquals("42", values["orderId"])
        assertEquals("am", values["slot"])
        assertEquals("A", values["type"])
        assertEquals("false", values["notify"])
        assertFalse("nope" in values)
    }

    @Test
    fun keptValuesSurviveButAPrefillWins() {
        val kept = mapOf("orderId" to "7", "reason" to "Typed")
        val values = FormValues.initial(form, prefill = mapOf("orderId" to "42"), previous = kept)
        assertEquals("42", values["orderId"])
        assertEquals("Typed", values["reason"])
    }

    @Test
    fun requiredFieldsMustBeFilledAndNumbersMustParse() {
        val values = FormValues.initial(form) + mapOf("days" to "three")
        assertEquals(
            mapOf("orderId" to "Required", "days" to "Not a number", "at" to "Required"),
            FormValues.errors(form, values),
        )
        listOf("-12", "3.5", " 4 ", "0", ".5").forEach { assertTrue(it, FormValues.isNumber(it)) }
        listOf("abc", "1,5", "--1", "NaN", "Infinity", "").forEach { assertFalse(it, FormValues.isNumber(it)) }
    }

    @Test
    fun anEmptyOptionalNumberIsFine() {
        val values = FormValues.initial(form) + mapOf("orderId" to "42", "at" to "2026-12-10T18:30:00+05:30")
        assertTrue(FormValues.errors(form, values).isEmpty())
    }

    @Test
    fun submitGetsEveryKeyAsTextWithNumbersTrimmed() {
        val values = FormValues.initial(form) + mapOf("orderId" to " 42 ", "days" to " -3.5 ")
        val sent = FormValues.submitted(form, values)
        assertEquals(form.fields.map { it.key }.toSet(), sent.keys)
        assertEquals(" 42 ", sent["orderId"])
        assertEquals("-3.5", sent["days"])
        assertEquals("", sent["on"])
    }

    @Test
    fun datesAreYearMonthDay() {
        assertEquals("2026-12-10", FormValues.date(2026, 12, 10))
        assertEquals("0999-01-02", FormValues.date(999, 1, 2))
    }

    @Test
    fun dateTimesCarryTheDeviceOffsetAtThatInstant() {
        assertEquals("2026-12-10T18:30:00+05:30", FormValues.dateTime(2026, 12, 10, 18, 30, zone("Asia/Kolkata")))
        assertEquals("2026-12-10T09:05:00-08:00", FormValues.dateTime(2026, 12, 10, 9, 5, zone("America/Los_Angeles")))
        assertEquals("2026-07-10T09:05:00-07:00", FormValues.dateTime(2026, 7, 10, 9, 5, zone("America/Los_Angeles")))
        assertEquals("2026-12-10T00:00:00+00:00", FormValues.dateTime(2026, 12, 10, 0, 0, zone("UTC")))
        assertEquals("2026-12-10T23:59:00+05:45", FormValues.dateTime(2026, 12, 10, 23, 59, zone("Asia/Kathmandu")))
    }

    @Test
    fun valuesShowOnTheDevicesClock() {
        val kolkata = zone("Asia/Kolkata")
        val long = "EEE, d MMM yyyy, h:mm a"
        assertEquals(
            "Thu, 10 Dec 2026, 6:30 PM",
            FormValues.readable("2026-12-10T18:30:00+05:30", long, Locale.US, kolkata),
        )
        assertEquals("Thu, 10 Dec 2026, 6:30 PM", FormValues.readable("2026-12-10T13:00:00Z", long, Locale.US, kolkata))
        assertEquals("Thu, 10 Dec 2026, 6:30 PM", FormValues.readable("2026-12-10T18:30", long, Locale.US, kolkata))
        assertEquals(
            "Thu, 10 Dec 2026, 18:30",
            FormValues.readable("2026-12-10T13:00:00.250+0000", "EEE, d MMM yyyy, HH:mm", Locale.US, kolkata),
        )
        assertEquals(
            "Thu, 10 Dec 2026",
            FormValues.readable("2026-12-10", "EEE, d MMM yyyy", Locale.US, zone("America/Los_Angeles")),
        )
        assertNull(FormValues.readable("tomorrow", long))
        assertNull(FormValues.readable("2026-02-30", long))
    }

    @Test
    fun pickersOpenOnTheValue() {
        val moment = FormValues.local("2026-12-10T13:00:00Z", zone("Asia/Kolkata"))!!
        assertEquals(
            listOf(2026, 11, 10, 18, 30),
            listOf(
                Calendar.YEAR,
                Calendar.MONTH,
                Calendar.DAY_OF_MONTH,
                Calendar.HOUR_OF_DAY,
                Calendar.MINUTE,
            ).map(moment::get),
        )
        assertNull(FormValues.local(""))
    }

    private fun zone(id: String) = TimeZone.getTimeZone(id)
}
