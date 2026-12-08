import Foundation

extension Bugeye {
    /// Shows a value on its section page, read off the main thread when the page opens, for up to 2 s.
    public static func registerInfo(
        _ id: String, title: String, section: String = "App", secret: Bool = false,
        value: @escaping @Sendable () async throws -> String?
    ) {
        addTool(id, title: title, section: section, kind: .info(secret: secret, value: value))
    }

    /// Adds a button that runs `run` off the main thread and shows the text it returns, or "Done".
    public static func registerAction(
        _ id: String, title: String, section: String = "App", confirm: String? = nil, destructive: Bool = false,
        run: @escaping @Sendable () async throws -> String?
    ) {
        addTool(id, title: title, section: section, kind: .action(confirm: confirm, destructive: destructive, run: run))
    }

    /// Adds a picker of `options`: `current` is read off the main thread, `select` runs on it.
    public static func registerChoice(
        _ id: String, title: String, options: [String], section: String = "App", note: String? = nil,
        current: @escaping @Sendable () async throws -> String?,
        select: @escaping @MainActor @Sendable (String) throws -> Void
    ) {
        addTool(
            id, title: title, section: section,
            kind: .choice(options: options, note: note, current: current, select: select))
    }

    /// Adds a form; `submit` gets every field's text by key, off the main thread.
    public static func registerForm(
        _ id: String, title: String, section: String = "App", submitLabel: String = "Submit", fields: [FormField],
        submit: @escaping @Sendable ([String: String]) async throws -> FormResult
    ) {
        addTool(
            id, title: title, section: section,
            kind: .form(ToolForm(fields: fields, submitLabel: submitLabel, submit: submit)))
    }

    /// Adds a button to Network call detail for calls `matches` accepts; it opens `form` filled in by `prefill`.
    public static func registerCallAction(
        _ id: String, title: String, form: String,
        matches: @escaping @Sendable (CallInfo) async throws -> Bool,
        prefill: @escaping @Sendable (CallInfo) async throws -> [String: String]
    ) {
        addTool(id, title: title, section: nil, kind: .callAction(form: form, matches: matches, prefill: prefill))
    }

    /// Adds text to exported sessions, in `app-data.json`. Read at export time, for up to 2 s.
    public static func registerSessionData(
        _ id: String, title: String, contentType: String = "application/json",
        data: @escaping @Sendable () async throws -> String?
    ) {
        addTool(id, title: title, section: nil, kind: .sessionData(contentType: contentType, data: data))
    }

    /// Gives the section `title` an icon on Home; nil goes back to the title's first letter. Shows only with tools.
    public static func registerSection(_ title: String, icon: BugeyeIcon? = nil) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        ToolRegistry.shared.setIcon(icon, for: title)
    }

    /// Removes the tool registered under `id`; an unknown id does nothing.
    public static func unregisterTool(_ id: String) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        ToolRegistry.shared.unregister(id)
    }

    static func addTool(_ id: String, title: String, section: String?, kind: ToolItem.Kind) {
        guard BugeyeHub.isAllowedInThisBuild else { return }
        ToolRegistry.shared.register(ToolItem(id: id, title: title, section: section, kind: kind))
    }
}

/// A field of a form registered with `Bugeye.registerForm`. Its value reaches `submit` as text.
public struct FormField: Sendable {
    enum Kind: Sendable, Equatable {
        case text(placeholder: String?, multiline: Bool)
        case number
        case choice([String])
        case toggle
        case date
        case dateTime
    }

    let key: String
    let label: String
    let kind: Kind
    let required: Bool
    /// In the field's text format; empty when there is none.
    let defaultValue: String

    /// Text as typed.
    public static func text(
        _ key: String, label: String, placeholder: String? = nil, required: Bool = false, default value: String? = nil,
        multiline: Bool = false
    ) -> FormField {
        FormField(
            key: key, label: label, kind: .text(placeholder: placeholder, multiline: multiline), required: required,
            defaultValue: value ?? "")
    }

    /// A decimal such as `-12` or `3.5`.
    public static func number(_ key: String, label: String, required: Bool = false, default value: Double? = nil)
        -> FormField
    {
        FormField(
            key: key, label: label, kind: .number, required: required,
            defaultValue: value.map(FormInput.numberText) ?? "")
    }

    /// One of `options`: `default` when it is one, else the first.
    public static func choice(_ key: String, label: String, options: [String], default value: String? = nil)
        -> FormField
    {
        let chosen = value.flatMap { options.contains($0) ? $0 : nil } ?? options.first ?? ""
        return FormField(key: key, label: label, kind: .choice(options), required: false, defaultValue: chosen)
    }

    /// `true` or `false`.
    public static func toggle(_ key: String, label: String, default value: Bool = false) -> FormField {
        FormField(key: key, label: label, kind: .toggle, required: false, defaultValue: value ? "true" : "false")
    }

    /// `yyyy-MM-dd`.
    public static func date(_ key: String, label: String, required: Bool = false, default value: Date? = nil)
        -> FormField
    {
        FormField(
            key: key, label: label, kind: .date, required: required,
            defaultValue: value.map { FormInput.dateText($0) } ?? "")
    }

    /// ISO 8601 with the device's offset, such as `2026-12-10T18:30:00+05:30`.
    public static func dateTime(_ key: String, label: String, required: Bool = false, default value: Date? = nil)
        -> FormField
    {
        FormField(
            key: key, label: label, kind: .dateTime, required: required,
            defaultValue: value.map { FormInput.dateTimeText($0) } ?? "")
    }
}

/// What a form's `submit` returns, shown under the form.
public struct FormResult: Equatable, Sendable {
    let isSuccess: Bool
    let message: String?
    let body: String?

    /// `body` shows in Bugeye's body viewer, pretty-printed when it is JSON.
    public static func success(_ message: String? = nil, body: String? = nil) -> FormResult {
        FormResult(isSuccess: true, message: message, body: body)
    }

    /// `body` shows in Bugeye's body viewer, pretty-printed when it is JSON.
    public static func error(_ message: String, body: String? = nil) -> FormResult {
        FormResult(isSuccess: false, message: message, body: body)
    }
}

/// A captured call as call actions see it. Nothing is masked: it is the app's own data.
public struct CallInfo: Sendable {
    public let method: String
    public let url: URL
    /// Nil when there was no response.
    public let status: Int?
    public let requestHeaders: Headers
    public let responseHeaders: Headers
    /// Nil when absent, binary or too large to capture.
    public let requestBody: String?
    /// Nil when absent, binary or too large to capture.
    public let responseBody: String?
    /// True when a body was too large to capture, or not kept.
    public let bodyTruncated: Bool

    /// Header values by name, repeated headers joined with `, `. Lookups ignore case.
    public struct Headers: Sendable, Equatable {
        /// Every header, under the first spelling of its name.
        public let all: [String: String]

        public subscript(name: String) -> String? {
            all[name] ?? all.first { $0.key.caseInsensitiveCompare(name) == .orderedSame }?.value
        }
    }
}
