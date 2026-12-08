import SwiftUI

/// What a form was last filled with, by form id. Main thread; cleared when Bugeye closes.
final class FormDrafts {
    static let shared = FormDrafts()
    private var drafts: [String: [String: String]] = [:]

    func values(for formId: String) -> [String: String]? { drafts[formId] }
    func save(_ values: [String: String], for formId: String) { drafts[formId] = values }
    func clear() { drafts = [:] }
}

/// A form opened from a call: the values its call action returned, or why there are none.
struct FormLaunch: Identifiable {
    enum Note: Equatable {
        case filled(from: String)
        case failed(String)
    }

    let id = UUID()
    let formId: String
    var prefill: [String: String]?
    var note: Note?
}

final class FormModel: ObservableObject {
    let formId: String
    let note: FormLaunch.Note?
    /// Names this page to `ToolRuns`, which keeps a result only while a page shows it.
    let page = UUID()
    @Published var values: [String: String] {
        didSet { FormDrafts.shared.save(values, for: formId) }
    }
    @Published var problems: [String: String] = [:]

    /// From a call, the defaults with the prefill on top; otherwise what was typed last, or the defaults.
    init(formId: String, launch: FormLaunch?) {
        self.formId = formId
        note = launch?.note
        var fields: [FormField] = []
        if case .form(let form)? = ToolRegistry.shared.item(formId)?.kind { fields = form.fields }
        let defaults = FormInput.defaults(fields)
        if let launch {
            values = FormInput.prefilled(defaults, with: launch.prefill ?? [:], fields: fields)
        } else {
            let saved = FormDrafts.shared.values(for: formId) ?? [:]
            values = defaults.merging(saved.filter { defaults[$0.key] != nil }) { _, saved in saved }
        }
    }

    deinit { ToolRuns.shared.close(page) }

    func binding(_ key: String) -> Binding<String> {
        Binding(
            get: { self.values[key] ?? "" },
            set: {
                self.values[key] = Self.plainPunctuation($0)
                self.problems[key] = nil
            })
    }

    // The keyboard's Smart Punctuation would turn typed JSON quotes curly; form values are for code.
    static func plainPunctuation(_ text: String) -> String {
        var out = text
        for (curly, plain) in [("\u{201C}", "\""), ("\u{201D}", "\""), ("\u{2018}", "'"), ("\u{2019}", "'")] {
            out = out.replacingOccurrences(of: curly, with: plain)
        }
        return out
    }
}

/// A registered form: its fields, Submit, and the result with its body.
struct ToolFormView: View {
    let formId: String
    @ObservedObject private var registry = ToolRegistry.shared
    @ObservedObject private var runs = ToolRuns.shared
    @StateObject private var model: FormModel
    @StateObject private var copier = Copier()

    init(formId: String, launch: FormLaunch? = nil) {
        self.formId = formId
        _model = StateObject(wrappedValue: FormModel(formId: formId, launch: launch))
    }

    private static let resultAnchor = "bugeye.form.result"

    var body: some View {
        let item = registry.items.first { $0.id == formId }
        Group {
            if let item, case .form(let form) = item.kind {
                content(item, form)
            } else {
                EmptyState(
                    systemImage: "square.and.pencil", title: "Form not available",
                    message: "The app removed this form."
                )
                .bugeyeScreen(title: "Form")
            }
        }
        .onAppear { runs.show([formId], on: model.page) }
    }

    private func content(_ item: ToolItem, _ form: ToolForm) -> some View {
        let state = runs.state(formId)
        return VStack(spacing: 0) {
            ScrollViewReader { scroller in
                ScrollView {
                    VStack(alignment: .leading, spacing: Space.s16) {
                        if let note = model.note { noteCallout(note) }
                        VStack(alignment: .leading, spacing: Space.s20) {
                            ForEach(form.fields, id: \.key) { field in fieldView(field) }
                        }
                        .bugeyeCard()
                        switch state {
                        case .running(let since): FormRunning(since: since).id(Self.resultAnchor)
                        case .finished(let result): resultCard(result).id(Self.resultAnchor)
                        case nil: EmptyView()
                        }
                    }
                    .padding(.horizontal, Space.gutter).padding(.top, Space.s4).padding(.bottom, Space.s24)
                }
                .dismissesKeyboardOnScroll()
                .onChange(of: state) { _ in
                    withAnimation(Motion.ease(Motion.base)) { scroller.scrollTo(Self.resultAnchor, anchor: .bottom) }
                }
            }
            FooterBar {
                BugeyeButton(title: form.submitLabel, identifier: "bugeye.form.submit") { submit(item, form) }
                    .disabled(runs.isRunning(formId))
            }
        }
        .bugeyeScreen(title: item.title, subtitle: item.section)
    }

    private func submit(_ item: ToolItem, _ form: ToolForm) {
        UIApplication.shared.dismissKeyboard()
        let problems = FormInput.problems(model.values, fields: form.fields)
        withAnimation(Motion.ease()) { model.problems = problems }
        guard problems.isEmpty else { return }
        let values = FormInput.submitted(model.values, fields: form.fields)
        runs.start(item.id) { await ToolCalls.submit(form, values: values) }
    }

    // MARK: Fields

    @ViewBuilder
    private func fieldView(_ field: FormField) -> some View {
        if field.kind == .toggle {
            Toggle(isOn: toggleBinding(field.key)) {
                Text(field.label).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
            }
            .toggleStyle(BugeyeToggleStyle())
            .accessibilityIdentifier("bugeye.form.\(field.key)")
        } else {
            FieldGroup(label: field.label) {
                if field.required {
                    Text("Required").font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textTertiary)
                }
            } content: {
                control(field)
                if let problem = model.problems[field.key] {
                    Text(problem).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.dangerText)
                        .accessibilityIdentifier("bugeye.form.problem.\(field.key)")
                }
            }
        }
    }

    @ViewBuilder
    private func control(_ field: FormField) -> some View {
        switch field.kind {
        case .text(let placeholder, let multiline):
            textField(field.key, placeholder: placeholder, multiline: multiline, numeric: false)
        case .number: textField(field.key, placeholder: nil, multiline: false, numeric: true)
        case .choice(let options): choiceField(field.key, options: options)
        case .date, .dateTime: dateField(field)
        case .toggle: EmptyView()
        }
    }

    private func textField(_ key: String, placeholder: String?, multiline: Bool, numeric: Bool) -> some View {
        let text = model.binding(key)
        // The placeholder wraps rather than truncating, and the well grows to hold it.
        return ZStack(alignment: .topLeading) {
            if let placeholder, text.wrappedValue.isEmpty {
                Text(placeholder).foregroundColor(BugeyeTheme.textTertiary).fixedSize(horizontal: false, vertical: true)
                    .allowsHitTesting(false).accessibilityHidden(true)
            }
            if multiline {
                TextField("", text: text, axis: .vertical).lineLimit(3...8)
            } else {
                TextField("", text: text)
            }
        }
        .font(.bugeye(.body)).foregroundColor(BugeyeTheme.textPrimary).tint(BugeyeTheme.accentText)
        .autocapitalization(.none).disableAutocorrection(true)
        .keyboardType(numeric ? .numbersAndPunctuation : .default)
        .modifier(FieldWell())
        .accessibilityIdentifier("bugeye.form.\(key)")
    }

    private func choiceField(_ key: String, options: [String]) -> some View {
        let value = model.values[key] ?? ""
        return Menu {
            ForEach(options, id: \.self) { option in
                Button {
                    Haptics.tick()
                    model.binding(key).wrappedValue = option
                } label: {
                    if option == value { Label(option, systemImage: "checkmark") } else { Text(option) }
                }
            }
        } label: {
            HStack(spacing: Space.s8) {
                Text(value).font(.bugeye(.body)).foregroundColor(BugeyeTheme.textPrimary)
                    .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
                Image(systemName: "chevron.up.chevron.down").font(.system(size: 13, weight: .semibold))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            .modifier(FieldWell())
            .contentShape(Rectangle())
        }
        .accessibilityIdentifier("bugeye.form.\(key)")
    }

    @ViewBuilder
    private func dateField(_ field: FormField) -> some View {
        let withTime = field.kind == .dateTime
        let text = model.values[field.key] ?? ""
        let date = withTime ? FormInput.date(fromDateTimeText: text) : FormInput.date(fromDateText: text)
        if let date {
            HStack(spacing: Space.s8) {
                DatePicker(
                    field.label,
                    selection: Binding(
                        get: { date }, set: { model.binding(field.key).wrappedValue = format($0, withTime) }),
                    displayedComponents: withTime ? [.date, .hourAndMinute] : [.date]
                )
                .labelsHidden().datePickerStyle(.compact).environment(\.timeZone, FormInput.zone)
                Spacer(minLength: 0)
                if !field.required {
                    Button {
                        model.binding(field.key).wrappedValue = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill").font(.system(size: 18))
                            .foregroundColor(BugeyeTheme.textTertiary)
                            .frame(width: Space.touch, height: Space.touch).contentShape(Rectangle())
                    }
                    .buttonStyle(PressableStyle())
                    .accessibilityLabel("Clear \(field.label)")
                }
            }
            .accessibilityIdentifier("bugeye.form.\(field.key)")
        } else {
            BugeyeButton(
                title: withTime ? "Set date and time" : "Set date", symbol: "calendar", kind: .outline, small: true,
                identifier: "bugeye.form.\(field.key)"
            ) { model.binding(field.key).wrappedValue = format(Date(), withTime) }
        }
    }

    private func format(_ date: Date, _ withTime: Bool) -> String {
        withTime ? FormInput.dateTimeText(date) : FormInput.dateText(date)
    }

    private func toggleBinding(_ key: String) -> Binding<Bool> {
        let text = model.binding(key)
        return Binding(get: { text.wrappedValue == "true" }, set: { text.wrappedValue = $0 ? "true" : "false" })
    }

    // MARK: Note and result

    @ViewBuilder
    private func noteCallout(_ note: FormLaunch.Note) -> some View {
        switch note {
        case .filled(let call):
            Callout(symbol: "arrow.down.doc", tone: .accent, title: "Filled in from the call", message: call)
        case .failed(let message):
            Callout(
                symbol: "exclamationmark.triangle", tone: .danger, title: "Couldn't fill in from the call",
                message: message)
        }
    }

    private func resultCard(_ result: ToolCalls.RunResult) -> some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            RunResultLine(result: result, role: .bodyStrong)
            if let body = result.body, !body.isEmpty {
                HStack {
                    Text("Body").font(.bugeye(.supportingStrong)).foregroundColor(BugeyeTheme.textSecondary)
                    Spacer()
                    CopyButton(copied: copier.isCopied("body")) {
                        copier.copy(JsonDocument.ready(body)?.copyText ?? body, as: "body")
                    }
                }
                JsonText(text: body)
            }
        }
        .bugeyeCard()
        .accessibilityIdentifier("bugeye.form.result")
    }
}

/// The canvas-coloured well a form control sits in.
private struct FieldWell: ViewModifier {
    func body(content: Content) -> some View {
        content
            .padding(.horizontal, Space.s12).padding(.vertical, Space.s12).frame(minHeight: Space.touch)
            .background(BugeyeTheme.canvas, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
    }
}

/// A spinner with "Running…", then "Still running…" once a run passes 30 s.
private struct FormRunning: View {
    let since: Date

    var body: some View {
        HStack(spacing: Space.s12) {
            ProgressView()
            TimelineView(.periodic(from: Date(), by: 1)) { context in
                Text(context.date.timeIntervalSince(since) >= ToolCalls.slowAfter ? "Still running…" : "Running…")
                    .font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)
            }
        }
        .bugeyeCard()
    }
}
