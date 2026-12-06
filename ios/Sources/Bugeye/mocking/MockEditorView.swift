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

    init(rule: MockRule, onSave: @escaping (MockRule) -> Void) {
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

    private var cancelButton: some View {
        Button("Cancel") {
            if isDirty { confirmingDiscard = true } else { dismiss() }
        }
        .foregroundColor(BugeyeTheme.textSecondary)
    }

    private var saveButton: some View {
        Button("Save") {
            onSave(assembledRule())
            dismiss()
        }
        .font(.bugeye(.body, .semibold))
        .foregroundColor(canSave ? BugeyeTheme.accent : BugeyeTheme.textSecondary)
        .disabled(!canSave)
    }

    private var navBar: some View {
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(spacing: 8) {
                    HStack {
                        cancelButton
                        Spacer()
                        saveButton
                    }
                    navTitle
                }
            } else {
                HStack {
                    cancelButton
                    Spacer()
                    navTitle
                    Spacer()
                    saveButton
                }
            }
        }
        .lineLimit(1)
        .padding(16)
        .background(BugeyeTheme.surface)
    }

    private var navTitle: some View {
        Text("Mock Rule")
            .font(.bugeye(.headline))
            .foregroundColor(BugeyeTheme.textPrimary)
    }

    /// Segments suit short lists at normal sizes; at large sizes they crowd, so a menu takes over.
    private func choice<Value: Hashable, Label: View>(
        _ title: String, selection: Binding<Value>, options: [Value], @ViewBuilder label: @escaping (Value) -> Label
    ) -> some View {
        Group {
            if dynamicTypeSize > .large {
                SwiftUI.Picker(title, selection: selection) {
                    ForEach(options, id: \.self) { label($0).tag($0) }
                }
                .pickerStyle(.menu)
                .tint(BugeyeTheme.accent)
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                SwiftUI.Picker(title, selection: selection) {
                    ForEach(options, id: \.self) { label($0).tag($0) }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 2)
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
            navBar

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    field("Name") {
                        textField("e.g. Force config failure", text: $name)
                    }
                    field("Method") {
                        choice("Method", selection: $method, options: Self.methods) { Text($0) }
                    }
                    field("URL match") {
                        VStack(alignment: .leading, spacing: 8) {
                            choice("URL match", selection: $urlType, options: Array(MockMatchType.allCases)) {
                                Text($0.label)
                            }
                            textField("e.g. /api/v1/config", text: $pattern)
                            if urlType == .regex, original.isRegexTooSlow,
                                pattern.trimmingCharacters(in: .whitespaces) == original.match.url.value
                            {
                                Text("This pattern is too slow and is ignored.")
                                    .font(.bugeye(.footnote))
                                    .foregroundColor(BugeyeTheme.textSecondary)
                            }
                            Toggle(isOn: $caseSensitive) {
                                Text("Case sensitive")
                                    .font(.bugeye(.footnote))
                                    .foregroundColor(BugeyeTheme.textPrimary)
                            }
                            .tint(BugeyeTheme.accent)
                        }
                    }
                    field("Query must include") {
                        pairEditor(
                            $queryRows, addLabel: "Add query condition",
                            namePlaceholder: "name", valuePlaceholder: "any value")
                    }
                    field("Request headers must include") {
                        pairEditor(
                            $headerConditionRows, addLabel: "Add header condition",
                            namePlaceholder: "name", valuePlaceholder: "any value")
                    }
                    field("Action") {
                        choice("Action", selection: $actionKind, options: ActionKind.allCases) { Text($0.rawValue) }
                    }
                    if actionKind == .respond {
                        field("Status code") {
                            textField("200", text: $statusCode)
                                .keyboardType(.numberPad)
                        }
                        field("Response headers") {
                            pairEditor(
                                $responseHeaders, addLabel: "Add header",
                                namePlaceholder: "Content-Type", valuePlaceholder: "application/json")
                        }
                        field(
                            "Response body", accessory: { bodyTools },
                            content: {
                                bodyPreview
                                if !bodyIsValid {
                                    Text("The body is not valid base64. Fix it to save.")
                                        .font(.bugeye(.caption))
                                        .foregroundColor(BugeyeTheme.error)
                                        .accessibilityIdentifier("bugeye.mock.base64Error")
                                }
                            })
                    }
                    if actionKind == .fail {
                        field("Error") {
                            SwiftUI.Picker("Error", selection: $failure) {
                                ForEach(MockFailure.allCases) { Text($0.label).tag($0) }
                            }
                            .pickerStyle(.menu)
                            .tint(BugeyeTheme.accent)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        field(failure == .custom ? "Error message (required)" : "Error message") {
                            textField(
                                failure == .custom
                                    ? "shown as the error’s description"
                                    : "blank = the system’s wording", text: $failureMessage)
                        }
                    }
                    field("Delay (ms, up to \(MockRule.maxDelayMs))") {
                        textField("0", text: $delayMs)
                            .keyboardType(.numberPad)
                    }
                }
                .padding(16)
            }
        }
        .background(BugeyeTheme.background.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .onAppear { if baseline == nil { baseline = assembledRule() } }
        .interactiveDismissDisabled(isDirty)
        .confirmationDialog("Discard changes?", isPresented: $confirmingDiscard, titleVisibility: .visible) {
            Button("Discard", role: .destructive) { dismiss() }
            Button("Keep editing", role: .cancel) {}
        } message: {
            Text("Your edits to this rule have not been saved.")
        }
        .fullScreenCover(isPresented: $editingBody) {
            PayloadEditorView(text: $mockBody) { editingBody = false }
        }
    }

    private func field<Content: View>(_ label: String, @ViewBuilder content: () -> Content) -> some View {
        field(label, accessory: { EmptyView() }, content: content)
    }

    private func field<Accessory: View, Content: View>(
        _ label: String,
        @ViewBuilder accessory: () -> Accessory,
        @ViewBuilder content: () -> Content
    ) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                Text(label.uppercased())
                    .font(.bugeye(.caption2, .semibold))
                    .foregroundColor(BugeyeTheme.textSecondary)
                Spacer()
                accessory()
            }
            content()
        }
    }

    @ViewBuilder
    private var bodyTools: some View {
        let isBlank = mockBody.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        if !isBlank {
            let isJSON = JsonColorizer.prettyPrintedIfJSON(mockBody) != nil
            Text(isJSON ? "Valid JSON" : "Not JSON")
                .font(.bugeye(.caption2, .bold))
                .foregroundColor(isJSON ? BugeyeTheme.success : BugeyeTheme.error)
        }
        Button(isBlank ? "Add body" : "Edit") { editingBody = true }
            .font(.bugeye(.caption2, .semibold))
            .foregroundColor(BugeyeTheme.accent)
            .accessibilityIdentifier("bugeye.mock.editBody")
    }

    private var bodyIsLong: Bool {
        mockBody.count > Self.previewCharacters
            || mockBody.split(separator: "\n", omittingEmptySubsequences: false).count > Self.previewLines
    }

    /// Read-only, since an editable field nested in this form's scroll would fight it.
    private var bodyPreview: some View {
        VStack(alignment: .leading, spacing: 6) {
            Button {
                editingBody = true
            } label: {
                Group {
                    if mockBody.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text("No response body. Tap to add one.")
                            .foregroundColor(BugeyeTheme.textSecondary)
                    } else {
                        Text(
                            JsonColorizer.highlighted(
                                String(mockBody.prefix(bodyExpanded ? Self.expandedCharacters : Self.previewCharacters))
                            )
                        )
                        .lineLimit(bodyExpanded ? nil : Self.previewLines)
                    }
                }
                .font(.caption.monospaced())
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(10)
                .background(BugeyeTheme.editorSurface)
                .cornerRadius(8)
            }
            .buttonStyle(.plain)
            if bodyIsLong {
                Button(bodyExpanded ? "Show less" : "Show more") { bodyExpanded.toggle() }
                    .font(.bugeye(.caption2, .semibold))
                    .foregroundColor(BugeyeTheme.accent)
                    .accessibilityIdentifier("bugeye.mock.expandBody")
                if bodyExpanded, mockBody.count > Self.expandedCharacters {
                    Text("Showing the first \(Self.expandedCharacters) characters. Edit to see the rest.")
                        .font(.bugeye(.caption2))
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
            }
        }
    }

    private static let previewCharacters = 1_200
    private static let previewLines = 12
    private static let expandedCharacters = 12_000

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
                Label(addLabel, systemImage: "plus.circle")
                    .font(.bugeye(.footnote, .semibold))
                    .foregroundColor(BugeyeTheme.accent)
            }
        }
    }

    private func textField(_ placeholderText: String, text: Binding<String>) -> some View {
        TextField("", text: text)
            .placeholder(shown: text.wrappedValue.isEmpty, text: placeholderText)
            .font(.footnote.monospaced())
            .foregroundColor(BugeyeTheme.textPrimary)
            .tint(BugeyeTheme.accent)
            .autocapitalization(.none)
            .disableAutocorrection(true)
            .padding(10)
            .background(BugeyeTheme.surfaceRaised)
            .cornerRadius(8)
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
