package dev.bugeye.tools

/** Reads a value for Bugeye to show or export. Null means there is none. */
public fun interface InfoValue {
    public fun read(): String?
}

/** Runs an action. Return a line to show, or null for "Done". */
public fun interface ActionRun {
    public fun run(): String?
}

/** Applies the option picked in a choice, on the main thread. */
public fun interface ChoiceSelect {
    public fun select(option: String)
}

/** Declares a form's fields and its submit handler. */
public fun interface FormContent {
    public fun FormBuilder.define()
}

/** Handles a submitted form. [values] maps every field key to its text. */
public fun interface FormSubmit {
    public fun submit(values: Map<String, String>): FormResult
}

/** Whether a call action applies to [call]. */
public fun interface CallMatch {
    public fun matches(call: CallInfo): Boolean
}

/** Form values taken from [call], by field key. */
public fun interface CallPrefill {
    public fun prefill(call: CallInfo): Map<String, String>
}
