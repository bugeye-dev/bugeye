package dev.bugeye.tools

import dev.bugeye.BugeyeInternalApi

/** A registered custom tool, as the runtime receives it. [section] is null for tools without a page. */
@BugeyeInternalApi
public interface CustomTool {
    public val id: String
    public val title: String
    public val section: String?
}

@BugeyeInternalApi
public class InfoTool(
    override val id: String,
    override val title: String,
    override val section: String,
    public val secret: Boolean,
    public val value: InfoValue,
) : CustomTool

@BugeyeInternalApi
public class ActionTool(
    override val id: String,
    override val title: String,
    override val section: String,
    public val confirm: String?,
    public val destructive: Boolean,
    public val run: ActionRun,
) : CustomTool

@BugeyeInternalApi
public class ChoiceTool(
    override val id: String,
    override val title: String,
    override val section: String,
    public val options: List<String>,
    public val note: String?,
    public val current: InfoValue,
    public val select: ChoiceSelect,
) : CustomTool

@BugeyeInternalApi
public class FormTool(
    override val id: String,
    override val title: String,
    override val section: String,
    public val submitLabel: String,
    public val fields: List<FormField>,
    public val submit: FormSubmit?,
) : CustomTool

@BugeyeInternalApi
public class CallActionTool(
    override val id: String,
    override val title: String,
    public val form: String,
    public val matches: CallMatch,
    public val prefill: CallPrefill,
) : CustomTool {
    override val section: String? get() = null
}

@BugeyeInternalApi
public class SessionDataTool(
    override val id: String,
    override val title: String,
    public val contentType: String,
    public val data: InfoValue,
) : CustomTool {
    override val section: String? get() = null
}

/** Runs the app's [content], which may throw. */
internal fun formOf(id: String, title: String, section: String, submitLabel: String, content: FormContent): FormTool {
    val builder = FormBuilder()
    with(content) { builder.define() }
    return FormTool(id, title, section, submitLabel, builder.fields.toList(), builder.submit)
}
