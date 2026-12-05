import SwiftUI

struct MockEditorView: View {
    @Environment(\.dismiss) private var dismiss

    @State private var name: String
    @State private var method: String
    @State private var pattern: String
    @State private var isRegex: Bool
    @State private var actionKind: ActionKind
    @State private var statusCode: String
    @State private var contentType: String
    @State private var mockBody: String
    @State private var latencyMs: String
    @State private var failureMessage: String
    @State private var editingBody = false

    private let ruleId: UUID
    private let wasEnabled: Bool
    private let onSave: (MockRule) -> Void

    private enum ActionKind: String, CaseIterable, Identifiable {
        case mock = "Mock"
        case fail = "Fail"
        case passthrough = "Pass through"
        var id: String { rawValue }
    }

    private static let methods = ["ANY", "GET", "POST", "PUT", "PATCH", "DELETE"]

    init(rule: MockRule, onSave: @escaping (MockRule) -> Void) {
        self.ruleId = rule.id
        self.wasEnabled = rule.enabled
        self.onSave = onSave
        _name = State(initialValue: rule.name)
        _method = State(initialValue: rule.method?.uppercased() ?? "ANY")
        _pattern = State(initialValue: rule.pattern)
        _isRegex = State(initialValue: rule.isRegex)
        _latencyMs = State(initialValue: String(rule.latencyMs))
        _failureMessage = State(initialValue: rule.failureMessage ?? "")
        switch rule.action {
        case .mock(let status, let contentType, let body):
            _actionKind = State(initialValue: .mock)
            _statusCode = State(initialValue: String(status))
            _contentType = State(initialValue: contentType)
            _mockBody = State(initialValue: body)
        case .fail:
            _actionKind = State(initialValue: .fail)
            _statusCode = State(initialValue: "200")
            _contentType = State(initialValue: "application/json")
            _mockBody = State(initialValue: "")
        case .passthrough:
            _actionKind = State(initialValue: .passthrough)
            _statusCode = State(initialValue: "200")
            _contentType = State(initialValue: "application/json")
            _mockBody = State(initialValue: "")
        }
    }

    private var canSave: Bool {
        !pattern.trimmingCharacters(in: .whitespaces).isEmpty
    }

    var body: some View {
        VStack(spacing: 0) {
            // Pinned action bar — always visible regardless of how long the fields below grow.
            HStack {
                Button("Cancel") { dismiss() }
                    .foregroundColor(BugeyeTheme.textSecondary)
                Spacer()
                Text("Mock Rule")
                    .font(.headline)
                    .foregroundColor(BugeyeTheme.textPrimary)
                Spacer()
                Button("Save") {
                    onSave(assembledRule())
                    dismiss()
                }
                .font(.body.weight(.semibold))
                .foregroundColor(canSave ? BugeyeTheme.accent : BugeyeTheme.textSecondary)
                .disabled(!canSave)
            }
            .padding(16)
            .background(BugeyeTheme.surface)

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    field("Name") {
                        textField("e.g. Force config failure", text: $name)
                    }
                    field("Method") {
                        SwiftUI.Picker("Method", selection: $method) {
                            ForEach(Self.methods, id: \.self) { Text($0).tag($0) }
                        }
                        .pickerStyle(.segmented)
                    }
                    field("URL pattern") {
                        VStack(alignment: .leading, spacing: 8) {
                            textField("substring or regex, e.g. /api/v1/config", text: $pattern)
                            Toggle(isOn: $isRegex) {
                                Text("Treat as regular expression")
                                    .font(.footnote)
                                    .foregroundColor(BugeyeTheme.textPrimary)
                            }
                            .tint(BugeyeTheme.accent)
                        }
                    }
                    field("Action") {
                        SwiftUI.Picker("Action", selection: $actionKind) {
                            ForEach(ActionKind.allCases) { Text($0.rawValue).tag($0) }
                        }
                        .pickerStyle(.segmented)
                    }
                    if actionKind == .mock {
                        field("Status code") {
                            textField("200", text: $statusCode)
                                .keyboardType(.numberPad)
                        }
                        field("Content-Type") {
                            textField("application/json", text: $contentType)
                        }
                        field("Response body", accessory: { bodyTools }, content: {
                            bodyPreview
                        })
                    }
                    if actionKind == .fail {
                        field("Error message") {
                            textField("blank = “The network connection was lost.”", text: $failureMessage)
                        }
                    }
                    field("Latency (ms)") {
                        textField("0", text: $latencyMs)
                            .keyboardType(.numberPad)
                    }
                }
                .padding(16)
            }
        }
        .background(BugeyeTheme.background.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .fullScreenCover(isPresented: $editingBody) {
            PayloadEditorView(text: $mockBody) { editingBody = false }
        }
    }

    private func field<Content: View>(_ label: String, @ViewBuilder content: () -> Content) -> some View {
        field(label, accessory: { EmptyView() }, content: content)
    }

    private func field<Accessory: View, Content: View>(_ label: String,
                                                       @ViewBuilder accessory: () -> Accessory,
                                                       @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                Text(label.uppercased())
                    .font(.caption2.weight(.semibold))
                    .foregroundColor(BugeyeTheme.textSecondary)
                Spacer()
                accessory()
            }
            content()
        }
    }

    /// "Valid JSON" / "Not JSON", so a hand-edited body is checked before it is served — a typo
    /// otherwise surfaces as a decoding error that looks like an app bug — and the way into the editor.
    @ViewBuilder
    private var bodyTools: some View {
        let isBlank = mockBody.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        if !isBlank {
            let isJSON = JsonColorizer.prettyPrintedIfJSON(mockBody) != nil
            Text(isJSON ? "Valid JSON" : "Not JSON")
                .font(.caption2.weight(.bold))
                .foregroundColor(isJSON ? BugeyeTheme.success : BugeyeTheme.error)
        }
        Button(isBlank ? "Add body" : "Edit") { editingBody = true }
            .font(.caption2.weight(.semibold))
            .foregroundColor(BugeyeTheme.accent)
            .accessibilityIdentifier("bugeye.mock.editBody")
    }

    /// A read-only, coloured glimpse: an editable field nested in this form's scroll
    /// would fight it, so editing happens full screen. Only the first slice is coloured, so the
    /// cost stays fixed however large the captured response.
    private var bodyPreview: some View {
        Button { editingBody = true } label: {
            Group {
                if mockBody.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Text("No response body. Tap to add one.")
                        .foregroundColor(BugeyeTheme.textSecondary)
                } else {
                    Text(JsonColorizer.highlighted(String(mockBody.prefix(Self.previewCharacters))))
                        .lineLimit(12)
                }
            }
            .font(.caption.monospaced())
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(10)
            .background(BugeyeTheme.editorSurface)
            .cornerRadius(8)
        }
        .buttonStyle(.plain)
    }

    private static let previewCharacters = 1_200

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
        case .mock:
            action = .mock(statusCode: Int(statusCode) ?? 200,
                           contentType: contentType.isEmpty ? "application/json" : contentType,
                           body: mockBody)
        case .fail:
            action = .fail
        case .passthrough:
            action = .passthrough
        }
        let trimmedName = name.trimmingCharacters(in: .whitespaces)
        return MockRule(id: ruleId,
                                name: trimmedName.isEmpty ? "Rule \(pattern.prefix(30))" : trimmedName,
                                enabled: wasEnabled,
                                method: method == "ANY" ? nil : method,
                                pattern: pattern.trimmingCharacters(in: .whitespaces),
                                isRegex: isRegex,
                                action: action,
                                latencyMs: max(0, Int(latencyMs) ?? 0),
                                failureMessage: actionKind == .fail ? Self.nilIfBlank(failureMessage) : nil)
    }

    private static func nilIfBlank(_ value: String) -> String? {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }
}
