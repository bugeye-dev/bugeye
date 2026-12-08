package dev.bugeye.runtime.tools

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bugeye.runtime.json.JsonText
import dev.bugeye.runtime.theme.BugeyeButton
import dev.bugeye.runtime.theme.BugeyeField
import dev.bugeye.runtime.theme.BugeyeRadius
import dev.bugeye.runtime.theme.BugeyeSwitch
import dev.bugeye.runtime.theme.BugeyeText
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.BugeyeType
import dev.bugeye.runtime.theme.Callout
import dev.bugeye.runtime.theme.Card
import dev.bugeye.runtime.theme.Chip
import dev.bugeye.runtime.theme.FooterBar
import dev.bugeye.runtime.theme.Icon
import dev.bugeye.runtime.theme.Screen
import dev.bugeye.runtime.theme.Symbol
import dev.bugeye.runtime.theme.ToneKind
import dev.bugeye.runtime.theme.VGap
import dev.bugeye.tools.FormField
import dev.bugeye.tools.FormTool
import java.util.Calendar
import java.util.Locale

/** A form, its fields kept while the panel is open, and the last result under them. */
@Composable
internal fun ToolFormScreen(
    form: FormTool,
    session: ToolSession,
    runner: ToolRunner,
    prefill: PrefillRequest?,
    onBack: () -> Unit,
) {
    var note by remember(prefill) { mutableStateOf<Prefill?>(null) }
    var ready by remember(prefill) { mutableStateOf(prefill == null || session.appliedPrefill === prefill) }

    // A SnapshotStateMap, so edits recompose; the state only swaps it when a prefill arrives.
    @Suppress("MutableCollectionMutableState")
    var values by remember(form) { mutableStateOf(session.values(form)) }
    var errors by remember(form) { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(prefill) {
        if (prefill == null || session.appliedPrefill === prefill) return@LaunchedEffect
        session.appliedPrefill = prefill
        val filled = CallActions.prefill(prefill, runner)
        values = session.values(form, filled.values, reset = true)
        note = filled
        ready = true
    }
    val running = session.runs[form.id]
    val result = session.results[form.id]
    val scroll = rememberScrollState()
    LaunchedEffect(result) { if (result != null) scroll.animateScrollTo(scroll.maxValue) }

    Screen(
        title = form.title,
        onBack = onBack,
        footer = {
            FooterBar {
                BugeyeButton(
                    label = when {
                        running?.slow == true -> "Still running…"
                        running != null -> "Running…"
                        else -> form.submitLabel
                    },
                    enabled = ready && running == null,
                    onClick = {
                        errors = FormValues.errors(form, values)
                        if (errors.isEmpty()) session.submit(form, FormValues.submitted(form, values))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    ) {
        if (ready) FormBody(form, values, errors, prefill, note, result, scroll)
    }
}

@Composable
private fun FormBody(
    form: FormTool,
    values: SnapshotStateMap<String, String>,
    errors: Map<String, String>,
    prefill: PrefillRequest?,
    note: Prefill?,
    result: ToolResult?,
    scroll: ScrollState,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (prefill != null && note != null) PrefillNote(prefill, note)
        form.fields.forEach { field ->
            Column {
                FieldInput(field, values[field.key].orEmpty()) { values[field.key] = it }
                errors[field.key]?.let {
                    VGap.H6()
                    BugeyeText(it, BugeyeType.supporting, color = BugeyeTheme.colors.dangerText)
                }
            }
        }
        if (result != null) ResultCard(result)
    }
}

@Composable
private fun PrefillNote(prefill: PrefillRequest, note: Prefill) {
    val call = prefill.call
    val path = call.url.substringAfter("://").substringAfter('/', "").substringBefore('?')
    if (note.error == null) {
        Callout(Symbol.Info, ToneKind.Accent, "Filled from a call", "${call.method} /$path")
    } else {
        Callout(Symbol.Warning, ToneKind.Amber, "Couldn't fill from the call", note.error)
    }
}

@Composable
private fun FieldInput(field: FormField, value: String, onChange: (String) -> Unit) {
    val label = if (field.required) "${field.label} *" else field.label
    when (field.kind) {
        FormField.Kind.TEXT -> BugeyeField(
            value = value,
            onValueChange = onChange,
            label = label,
            placeholder = field.placeholder.orEmpty(),
            singleLine = !field.multiline,
            minLines = if (field.multiline) 3 else 1,
        )

        FormField.Kind.NUMBER -> BugeyeField(
            value = value,
            onValueChange = onChange,
            label = label,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )

        FormField.Kind.CHOICE -> ChoiceInput(label, field.options, value, onChange)

        FormField.Kind.TOGGLE -> Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BugeyeText(label, BugeyeType.bodyStrong, modifier = Modifier.weight(1f))
            BugeyeSwitch(checked = value == "true", onCheckedChange = { onChange(it.toString()) })
        }

        FormField.Kind.DATE, FormField.Kind.DATE_TIME -> DateInput(field, label, value, onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceInput(label: String, options: List<String>, value: String, onChange: (String) -> Unit) {
    Column {
        BugeyeText(label, BugeyeType.supportingStrong, color = BugeyeTheme.colors.textSecondary)
        VGap.H6()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option -> Chip(option, selected = option == value, onClick = { onChange(option) }) }
        }
    }
}

/** A field-shaped button that opens the platform pickers; an optional value can be cleared. */
@Composable
private fun DateInput(field: FormField, label: String, value: String, onChange: (String) -> Unit) {
    val colors = BugeyeTheme.colors
    val context = LocalContext.current
    val shape = RoundedCornerShape(BugeyeRadius.tile)
    val withTime = field.kind == FormField.Kind.DATE_TIME
    Column {
        BugeyeText(label, BugeyeType.supportingStrong, color = colors.textSecondary)
        VGap.H6()
        // The device's own order and 12/24-hour setting; onSubmit still gets ISO.
        val shown = remember(value, withTime) {
            val skeleton = when {
                !withTime -> "EEEdMMMyyyy"
                DateFormat.is24HourFormat(context) -> "EEEdMMMyyyyHHmm"
                else -> "EEEdMMMyyyyhmma"
            }
            FormValues.readable(value, DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .background(colors.surface, shape)
                .border(1.dp, colors.border, shape)
                .clip(shape)
                .clickable(role = Role.Button) { pick(context, value, withTime, colors.night, onChange) }
                .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BugeyeText(
                when {
                    value.isEmpty() -> if (withTime) "Pick a date and time" else "Pick a date"
                    else -> shown ?: value
                },
                // An unreadable value from the app shows as written.
                if (value.isNotEmpty() && shown == null) BugeyeType.mono else BugeyeType.body,
                color = if (value.isEmpty()) colors.textTertiary else colors.textPrimary,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            if (value.isNotEmpty() && !field.required) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clickable(role = Role.Button) { onChange("") }
                        .semantics { contentDescription = "Clear ${field.label}" },
                    contentAlignment = Alignment.Center,
                ) { Icon(Symbol.Close, colors.textTertiary, size = 18.dp) }
            }
        }
    }
}

private fun pick(context: Context, value: String, withTime: Boolean, night: Boolean, onChange: (String) -> Unit) {
    val start = FormValues.local(value) ?: Calendar.getInstance()
    val theme = if (night) {
        android.R.style.Theme_Material_Dialog_Alert
    } else {
        android.R.style.Theme_Material_Light_Dialog_Alert
    }
    DatePickerDialog(
        context,
        theme,
        { _, year, month, day ->
            if (!withTime) {
                onChange(FormValues.date(year, month + 1, day))
                return@DatePickerDialog
            }
            TimePickerDialog(
                context,
                theme,
                { _, hour, minute -> onChange(FormValues.dateTime(year, month + 1, day, hour, minute)) },
                start.get(Calendar.HOUR_OF_DAY),
                start.get(Calendar.MINUTE),
                DateFormat.is24HourFormat(context),
            ).show()
        },
        start.get(Calendar.YEAR),
        start.get(Calendar.MONTH),
        start.get(Calendar.DAY_OF_MONTH),
    ).show()
}

@Composable
private fun ResultCard(result: ToolResult) {
    val colors = BugeyeTheme.colors
    val failed = result is ToolResult.Failure
    Card {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (failed) Symbol.Error else Symbol.Check,
                if (failed) colors.dangerText else colors.successText,
                size = 20.dp,
            )
            BugeyeText(
                result.text,
                BugeyeType.bodyStrong,
                color = if (failed) colors.dangerText else colors.textPrimary,
                overflow = TextOverflow.Visible,
            )
        }
        result.body?.takeIf { it.isNotEmpty() }?.let {
            VGap.H12()
            JsonText(it)
        }
    }
}
