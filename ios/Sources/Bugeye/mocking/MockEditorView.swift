import SwiftUI

struct MockEditorView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    @State private var name: String
    @State private var method: String
    @State private var urlType: MockMatchType
    @State private var pattern: String
    @State private var caseSensitive: Bool
    @State private var queryRows: [PairRow]
    @State private var headerConditionRows: [PairRow]
    @State private var actionKind: ActionKind
    @State private var statusCode: String
    @State private var responseHeaders: [PairRow]
    @State private var bodyEncoding: MockBodyEncoding
    @State private var mockBody: String
    @State private var delayMs: String
    @State private var failure: MockFailure
    @State private var failureMessage: String
    @State private var editingBody = false
    @State private var bodyExpanded = false
    @State private var baseline: MockRule?
    @State private var confirmingDiscard = false

    private let ruleId: UUID
    private let original: MockRule
    private let wasEnabled: Bool
    private let onSave: (MockRule) -> Void
    private let bodyNote: String?

    struct PairRow: Identifiable, Equatable {
        let id = UUID()
        var name = ""
        var value = ""
    }

    private enum ActionKind: String, CaseIterable, Identifiable {
        case respond = "Respond"
        case fail = "Fail"
        case passthrough = "Pass through"
        var id: String { rawValue }
    }

    private static let methods = ["ANY", "GET", "POST", "PUT", "PATCH", "DELETE"]

    init(rule: MockRule, bodyNote: String? = nil, onSave: @escaping (MockRule) -> Void) {
        self.bodyNote = bodyNote
        self.ruleId = rule.id
        self.original = rule
        self.wasEnabled = rule.enabled
        self.onSave = onSave
        _name = State(initialValue: rule.name)
        _method = State(initialValue: rule.match.method?.uppercased() ?? "ANY")
        _urlType = State(initialValue: rule.match.url.type)
        _pattern = State(initialValue: rule.match.url.value)
        _caseSensitive = State(initialValue: rule.match.url.caseSensitive)
        _queryRows = State(initialValue: rule.match.query.map { PairRow(name: $0.name, value: $0.value ?? "") })
        _headerConditionRows = State(
            initialValue: rule.match.headers.map { PairRow(name: $0.name, value: $0.value ?? "") })
        _delayMs = State(initialValue: String(rule.delayMs))
        switch rule.action {
        case .respond(let status, let headers, let body, let encoding):
            _actionKind = State(initialValue: .respond)
            _statusCode = State(initialValue: String(status))
            _responseHeaders = State(initialValue: headers.map { PairRow(name: $0.name, value: $0.value) })
            _bodyEncoding = State(initialValue: encoding)
            _mockBody = State(initialValue: body)
            _failure = State(initialValue: .connectionLost)
            _failureMessage = State(initialValue: "")
        case .fail(let error, let message):
            _actionKind = State(initialValue: .fail)
            _statusCode = State(initialValue: "200")
            _responseHeaders = State(initialValue: [PairRow(name: "Content-Type", value: "application/json")])
            _bodyEncoding = State(initialValue: .utf8)
            _mockBody = State(initialValue: "")
            _failure = State(initialValue: error)
            _failureMessage = State(initialValue: message ?? "")
        case .passthrough:
            _actionKind = State(initialValue: .passthrough)
            _statusCode = State(initialValue: "200")
            _responseHeaders = State(initialValue: [PairRow(name: "Content-Type", value: "application/json")])
            _bodyEncoding = State(initialValue: .utf8)
            _mockBody = State(initialValue: "")
            _failure = State(initialValue: .connectionLost)
            _failureMessage = State(initialValue: "")
        }
    }

    private var bodyIsValid: Bool {
        actionKind != .respond || bodyEncoding.accepts(mockBody)
    }

    private var canSave: Bool {
        guard bodyIsValid else { return false }
        guard !pattern.trimmingCharacters(in: .whitespaces).isEmpty else { return false }
        if actionKind == .fail, failure == .custom {
            return !failureMessage.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
        return true
    }

    /// Short lists are pills, long ones scroll as chips, and large text sizes get a menu.
    private func choice<Value: Hashable>(
        _ title: String, selection: Binding<Value>, options: [Value], label: @escaping (Value) -> String
    ) -> some View {
        Group {
            if dynamicTypeSize > .large {
                SwiftUI.Picker(title, selection: selection) {
                    ForEach(options, id: \.self) { Text(label($0)).tag($0) }
                }
                .pickerStyle(.menu)
                .tint(BugeyeTheme.accentText)
                .frame(maxWidth: .infinity, alignment: .leading)
            } else if options.count > 3 {
                FilterChips(items: options.map { .init(value: $0, title: label($0)) }, selection: selection)
                    .padding(.horizontal, -Space.gutter)
            } else {
                Pills(items: options.map { .init(value: $0, title: label($0)) }, selection: selection)
            }
        }
    }

    /// Edits since the editor opened; an untouched draft leaves without a question.
    private var isDirty: Bool {
        guard let baseline else { return false }
        return assembledRule() != baseline
    }

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: Space.s16) {
                    StepCard(number: 1, title: "Match", hint: "Which calls this rule answers") {
                        FieldGroup(label: "Name", accessory: { EmptyView() }) {
                            textField("e.g. Force config failure", text: $name)
                        }
                        FieldGroup(label: "Method", accessory: { EmptyView() }) {
                            choice("Method", selection: $method, options: Self.methods) { $0 }
                        }
                        FieldGroup(label: "URL", accessory: { EmptyView() }) {
                            VStack(alignment: .leading, spacing: Space.s8) {
                                choice("URL match", selection: $urlType, options: Array(MockMatchType.allCases)) {
                                    $0.label
                                }
                                textField("e.g. /api/v1/config", text: $pattern)
                                if urlType == .regex, original.isRegexTooSlow,
                                    pattern.trimmingCharacters(in: .whitespaces) == original.match.url.value
                                {
                                    Text("This pattern is too slow and is ignored.")
                                        .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.dangerText)
                                }
                                Toggle(isOn: $caseSensitive) {
                                    Text("Case sensitive").font(.bugeye(.body)).foregroundColor(BugeyeTheme.textPrimary)
                                }
                                .toggleStyle(BugeyeToggleStyle())
                            }
                        }
                        FieldGroup(label: "Query must include", accessory: { EmptyView() }) {
                            pairEditor(
                                $queryRows, addLabel: "Add query condition",
                                namePlaceholder: "name", valuePlaceholder: "any value")
                        }
                        FieldGroup(label: "Request headers must include", accessory: { EmptyView() }) {
                            pairEditor(
                                $headerConditionRows, addLabel: "Add header condition",
                                namePlaceholder: "name", valuePlaceholder: "any value")
                        }
                    }
                    StepCard(number: 2, title: "Answer", hint: "What the app gets back") {
                        choice("Action", selection: $actionKind, options: ActionKind.allCases) { $0.rawValue }
                        if actionKind == .respond {
                            FieldGroup(label: "Status code", accessory: { EmptyView() }) {
                                textField("200", text: $statusCode).keyboardType(.numberPad)
                            }
                            FieldGroup(label: "Response headers", accessory: { EmptyView() }) {
                                pairEditor(
                                    $responseHeaders, addLabel: "Add header",
                                    namePlaceholder: "Content-Type", valuePlaceholder: "application/json")
                            }
                            FieldGroup(label: "Response body", accessory: { bodyTools }) {
                                bodyPreview
                                if let bodyNote {
                                    Text(bodyNote)
                                        .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                                        .accessibilityIdentifier("bugeye.mock.bodyNote")
                                }
                                if !bodyIsValid {
                                    Text("The body is not valid base64. Fix it to save.")
                                        .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.dangerText)
                                        .accessibilityIdentifier("bugeye.mock.base64Error")
                                }
                            }
                        }
                        if actionKind == .fail {
                            FieldGroup(label: "Error", accessory: { EmptyView() }) {
                                SwiftUI.Picker("Error", selection: $failure) {
                                    ForEach(MockFailure.allCases) { Text($0.label).tag($0) }
                                }
                                .pickerStyle(.menu)
                                .tint(BugeyeTheme.accentText)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            }
                            FieldGroup(
                                label: failure == .custom ? "Error message (required)" : "Error message",
                                accessory: { EmptyView() }
                            ) {
                                textField(
                                    failure == .custom
                                        ? "shown as the error’s description"
                                        : "blank = the system’s wording", text: $failureMessage)
                            }
                        }
                    }
                    StepCard(number: 3, title: "Delay", hint: "Up to \(MockRule.maxDelayMs) ms") {
                        textField("0", text: $delayMs).keyboardType(.numberPad)
                    }
                }
                .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
            }
            FooterBar {
                BugeyeButton(title: "Save", identifier: "bugeye.mock.save") {
                    onSave(assembledRule())
                    dismiss()
                }
                .disabled(!canSave)
            }
        }
        .bugeyeScreen(title: "Mock rule", back: false) {
            BarButton(symbol: "xmark", label: "Cancel", identifier: "bugeye.mock.cancel") {
                if isDirty { confirmingDiscard = true } else { dismiss() }
            }
        }
        .onAppear {
            guard baseline == nil else { return }
            // JSON is always shown formatted, so format it before taking the baseline; it is not an edit.
            if bodyEncoding == .utf8, let formatted = JsonFormatter.formattedText(mockBody) { mockBody = formatted }
            baseline = assembledRule()
        }
        .interactiveDismissDisabled(isDirty)
        .alert("Discard changes?", isPresented: $confirmingDiscard) {
            Button("Discard", role: .destructive) { dismiss() }
            Button("Keep editing", role: .cancel) {}
        } message: {
            Text("Your edits to this rule have not been saved.")
        }
        .fullScreenCover(isPresented: $editingBody) {
            PayloadEditorView(text: $mockBody) { editingBody = false }
        }
    }

    @ViewBuilder
    private var bodyTools: some View {
        let isBlank = mockBody.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        Button(isBlank ? "Add body" : "Edit") { editingBody = true }
            .font(.bugeye(.labelSmall))
            .foregroundColor(BugeyeTheme.accentText)
            .accessibilityIdentifier("bugeye.mock.editBody")
    }

    /// More rows than the preview shows. Big bodies are never short, so they skip formatting here.
    private var bodyIsLong: Bool {
        guard let document = JsonDocument.ready(mockBody) else { return true }
        return document.rowCount > Self.previewRows
    }

    private var bodyIsCut: Bool {
        guard let document = JsonDocument.ready(mockBody) else { return true }
        return document.rowCount > Self.expandedRows
    }

    /// Read-only, since an editable field nested in this form's scroll would fight it.
    private var bodyPreview: some View {
        VStack(alignment: .leading, spacing: 6) {
            Button {
                editingBody = true
            } label: {
                if mockBody.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Text("No response body. Tap to add one.")
                        .font(.bugeye(.mono))
                        .foregroundColor(BugeyeTheme.textSecondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(Space.s12)
                        .background(
                            BugeyeTheme.subtle, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
                } else {
                    JsonText(text: mockBody, maxRows: bodyExpanded ? Self.expandedRows : Self.previewRows)
                }
            }
            .buttonStyle(.plain)
            if bodyIsLong {
                Button(bodyExpanded ? "Show less" : "Show more") { bodyExpanded.toggle() }
                    .font(.bugeye(.supportingStrong))
                    .foregroundColor(BugeyeTheme.accentText)
                    .accessibilityIdentifier("bugeye.mock.expandBody")
                if bodyExpanded, bodyIsCut {
                    Text("Showing the first \(Self.expandedRows) lines. Edit to see the rest.")
                        .font(.bugeye(.supporting))
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
            }
        }
    }

    private static let previewRows = 12
    private static let expandedRows = 300

    private func pairEditor(
        _ rows: Binding<[PairRow]>, addLabel: String,
        namePlaceholder: String, valuePlaceholder: String
    ) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(rows) { $row in
                HStack(spacing: 6) {
                    textField(namePlaceholder, text: $row.name)
                    textField(valuePlaceholder, text: $row.value)
                    Button {
                        rows.wrappedValue.removeAll { $0.id == row.id }
                    } label: {
                        Image(systemName: "minus.circle.fill")
                            .foregroundColor(BugeyeTheme.textSecondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Remove")
                }
            }
            Button {
                rows.wrappedValue.append(PairRow())
            } label: {
                Label(addLabel, systemImage: "plus")
                    .font(.bugeye(.labelSmall))
                    .foregroundColor(BugeyeTheme.accentText)
            }
        }
    }

    private func textField(_ placeholderText: String, text: Binding<String>) -> some View {
        TextField("", text: text)
            .placeholder(shown: text.wrappedValue.isEmpty, text: placeholderText)
            .font(.bugeye(.mono))
            .foregroundColor(BugeyeTheme.textPrimary)
            .tint(BugeyeTheme.accentText)
            .autocapitalization(.none)
            .disableAutocorrection(true)
            .padding(.horizontal, Space.s12).frame(minHeight: 44)
            .background(BugeyeTheme.canvas, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
    }

    private func assembledRule() -> MockRule {
        let action: MockRule.Action
        switch actionKind {
        case .respond:
            let headers =
                responseHeaders
                .filter { !$0.name.trimmingCharacters(in: .whitespaces).isEmpty }
                .map { MockHeader(name: $0.name.trimmingCharacters(in: .whitespaces), value: $0.value) }
            action = .respond(
                status: min(max(Int(statusCode) ?? 200, 100), 599), headers: headers,
                body: mockBody, bodyEncoding: bodyEncoding)
        case .fail:
            action = .fail(error: failure, message: Self.nilIfBlank(failureMessage))
        case .passthrough:
            action = .passthrough
        }
        let trimmedName = name.trimmingCharacters(in: .whitespaces)
        func conditions(_ rows: [PairRow]) -> [MockCondition] {
            rows.filter { !$0.name.trimmingCharacters(in: .whitespaces).isEmpty }
                .map {
                    MockCondition(
                        name: $0.name.trimmingCharacters(in: .whitespaces),
                        value: $0.value.isEmpty ? nil : $0.value)
                }
        }
        return MockRule(
            id: ruleId,
            name: trimmedName.isEmpty ? "Rule \(pattern.prefix(30))" : trimmedName,
            enabled: wasEnabled,
            method: method == "ANY" ? nil : method,
            url: .init(
                type: urlType, value: pattern.trimmingCharacters(in: .whitespaces),
                caseSensitive: caseSensitive),
            query: conditions(queryRows),
            headers: conditions(headerConditionRows),
            action: action,
            delayMs: Self.clampedDelay(delayMs))
    }

    static func clampedDelay(_ text: String) -> Int {
        let digits = text.trimmingCharacters(in: .whitespaces)
        if let value = Int(digits) { return min(max(0, value), MockRule.maxDelayMs) }
        return !digits.isEmpty && digits.allSatisfy(\.isNumber) ? MockRule.maxDelayMs : 0
    }

    private static func nilIfBlank(_ value: String) -> String? {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }
}
