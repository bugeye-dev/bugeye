import SwiftUI

struct MockListView: View {
    @ObservedObject private var store = MockBook.shared
    @State private var editorDraft: MockRule?
    @State private var pickingFile = false
    @State private var importMessage: String?
    @State private var confirmingUnmaskedExport = false
    @State private var isImporting = false
    @State private var toast: String?

    var body: some View {
        List {
            ReadOnlyNotice(reason: store.readOnlyReason).listRowBackground(BugeyeTheme.background)
            Button(action: {
                editorDraft = MockRule(
                    name: "", url: .init(value: ""),
                    action: .respond(
                        status: 200, headers: [MockHeader(name: "Content-Type", value: "application/json")], body: "{}")
                )
            }) {
                Label("Add rule", systemImage: "plus.circle.fill")
                    .font(.bugeye(.footnote, .semibold))
                    .foregroundColor(BugeyeTheme.accent)
            }
            .listRowBackground(BugeyeTheme.background)

            Text(
                "The first enabled rule that matches wins. Matching calls never reach the network, except Pass through rules, which only add latency. Rules survive restarts."
            )
            .font(.bugeye(.caption))
            .foregroundColor(BugeyeTheme.textSecondary)
            .listRowBackground(BugeyeTheme.background)

            if store.rules.isEmpty {
                EmptyState(
                    systemImage: "wand.and.stars", title: "No mock rules yet",
                    message: "Add a rule here, or open a captured call and tap “Mock this call”."
                )
                .frame(height: 260)
                .listRowBackground(BugeyeTheme.background)
                .listRowSeparator(.hidden)
            }

            ForEach(store.rules) { rule in
                MockRuleRow(rule: rule) {
                    editorDraft = rule
                }
                .listRowBackground(BugeyeTheme.background)
                .listRowSeparatorTint(BugeyeTheme.surfaceRaised)
            }
            .onDelete { offsets in
                store.delete(at: offsets)
            }
        }
        .listStyle(.plain)
        .sheet(item: $editorDraft) { draft in
            MockEditorView(rule: draft) { saved in
                store.upsert(saved)
            }
        }
        .sheet(isPresented: $pickingFile) {
            JSONDocumentPicker { url in
                pickingFile = false
                guard let url else { return }
                importFile(url)
            }
        }
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Menu {
                    Button {
                        exportRules(masked: true)
                    } label: {
                        Label("Export (secrets masked)", systemImage: "square.and.arrow.up")
                    }
                    .disabled(store.rules.isEmpty)
                    Button {
                        confirmingUnmaskedExport = true
                    } label: {
                        Label("Export with secrets", systemImage: "exclamationmark.triangle")
                    }
                    .disabled(store.rules.isEmpty)
                    Button {
                        pickingFile = true
                    } label: {
                        Label("Import from file", systemImage: "doc")
                    }
                    .disabled(isImporting)
                    Button {
                        importClipboard()
                    } label: {
                        Label("Paste from clipboard", systemImage: "doc.on.clipboard")
                    }
                    .disabled(isImporting)
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .foregroundColor(BugeyeTheme.accent)
                }
                .accessibilityIdentifier("bugeye.mocks.transfer")
            }
        }
        .bugeyeToast($toast)
        .alert("Export with secrets", isPresented: $confirmingUnmaskedExport) {
            Button("Export") { exportRules(masked: false) }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(
                "Tokens and passwords in these rules are NOT hidden. Share the file only with people who may see them.")
        }
        .alert(
            "Import mock rules",
            isPresented: Binding(
                get: { importMessage != nil },
                set: { if !$0 { importMessage = nil } })
        ) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(importMessage ?? "")
        }
    }

    private func exportRules(masked: Bool) {
        let rules = store.rules
        DispatchQueue.global(qos: .userInitiated).async {
            let result = Result<URL, Error> {
                guard let data = MockRulesTransfer.exportData(rules, masked: masked) else {
                    throw MockRulesExportError.encodingFailed
                }
                return try ExportFiles.write(data, named: "mock-rules.json")
            }
            DispatchQueue.main.async {
                switch result {
                case .success(let url): OverlayPresenter.shared.share(fileURL: url)
                case .failure(let error):
                    importMessage = "Could not write the rules file: \(error.localizedDescription)"
                }
            }
        }
    }

    private func importFile(_ url: URL) {
        runImport { try MockRulesTransfer.readPickedCopy(at: url) }
    }

    private func importClipboard() {
        guard let text = UIPasteboard.general.string else {
            importMessage = "The clipboard has no text."
            return
        }
        runImport {
            guard text.utf8.count <= MockRulesTransfer.maxImportBytes else { throw MockImportError.tooLarge }
            return Data(text.utf8)
        }
    }

    private func runImport(_ load: @escaping () throws -> Data) {
        isImporting = true
        let store = store
        DispatchQueue.global(qos: .userInitiated).async {
            let result = Result { try store.importDocument(try load()) }
            DispatchQueue.main.async {
                isImporting = false
                switch result {
                case .success(let summary):
                    if summary.skipped > 0 || summary.renumbered > 0 || summary.added > 1 {
                        importMessage = summary.detail
                    } else {
                        toast = summary.message
                    }
                case .failure(let error):
                    importMessage = (error as? MockImportError)?.message ?? MockImportError.unreadable.message
                }
            }
        }
    }
}

private enum MockRulesExportError: Error, LocalizedError {
    case encodingFailed
    var errorDescription: String? { "the rules could not be encoded" }
}

struct MockRuleRow: View {
    let rule: MockRule
    let onEdit: () -> Void
    @ObservedObject private var store = MockBook.shared

    var body: some View {
        HStack(spacing: 10) {
            Button(action: onEdit) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(rule.name.isEmpty ? "(unnamed rule)" : rule.name)
                        .font(.bugeye(.footnote, .semibold))
                        .foregroundColor(BugeyeTheme.textPrimary)
                    HStack(spacing: 6) {
                        if let method = rule.match.method {
                            MethodBadge(method: method.uppercased())
                        } else {
                            Text("Any method")
                                .font(.bugeye(.caption2))
                                .foregroundColor(BugeyeTheme.textMuted)
                        }
                        Text(rule.match.url.type.rawValue)
                            .font(.bugeye(.caption2))
                            .foregroundColor(BugeyeTheme.textSecondary)
                        Text(rule.match.url.value)
                            .font(.caption2.monospaced())
                            .foregroundColor(BugeyeTheme.accent)
                            .lineLimit(1)
                    }
                    HStack(spacing: 6) {
                        Text(rule.outcomeSummary)
                            .font(.bugeye(.caption2, .semibold))
                            .foregroundColor(BugeyeTheme.mockBadge)
                        if rule.delayMs > 0 {
                            Text("+\(rule.delayMs) ms")
                                .font(.bugeye(.caption2))
                                .foregroundColor(BugeyeTheme.textSecondary)
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            Toggle(
                "",
                isOn: Binding(
                    get: { rule.enabled },
                    set: { store.setEnabled($0, for: rule.id) }
                )
            )
            .labelsHidden()
            .tint(BugeyeTheme.accent)
        }
        .padding(.vertical, 2)
    }
}
