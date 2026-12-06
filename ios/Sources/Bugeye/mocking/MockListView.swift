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
            VStack(alignment: .leading, spacing: Space.s12) {
                ReadOnlyNotice(reason: store.readOnlyReason)
                Callout(
                    symbol: "checklist", tone: .violet, title: "First matching rule wins",
                    message:
                        "Matching calls never reach the network, except Pass through rules, which only add latency. Rules survive restarts."
                )
            }
            .listRow()

            if store.rules.isEmpty {
                EmptyState(
                    systemImage: "checklist", title: "No mock rules yet",
                    message: "Add a rule here, or open a captured call and tap “Mock this call”.",
                    actionTitle: "Add rule", action: addRule
                )
                .frame(minHeight: 320)
                .listRow()
            }

            ForEach(store.rules) { rule in
                MockRuleRow(rule: rule) { editorDraft = rule }.listRow()
            }
            .onDelete { offsets in
                store.delete(at: offsets)
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .bugeyeScreen(
            title: "Mock rules",
            subtitle: "\(store.rules.filter(\.enabled).count) of \(counted(store.rules.count, "rule")) on"
        ) {
            transferMenu
            IconButton(
                symbol: "plus", label: "Add rule", primary: true, identifier: "bugeye.mocks.add", action: addRule)
        }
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

    private func addRule() {
        editorDraft = MockRule(
            name: "", url: .init(value: ""),
            action: .respond(
                status: 200, headers: [MockHeader(name: "Content-Type", value: "application/json")], body: "{}")
        )
    }

    private var transferMenu: some View {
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
            Image(systemName: "ellipsis").font(.system(size: 18, weight: .semibold))
                .foregroundColor(BugeyeTheme.textPrimary).frame(width: Space.touch, height: Space.touch)
                .contentShape(Rectangle())
        }
        .accessibilityLabel("Import and export")
        .accessibilityIdentifier("bugeye.mocks.transfer")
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
        HStack(spacing: Space.s12) {
            Button(action: onEdit) {
                VStack(alignment: .leading, spacing: Space.s2) {
                    Text(rule.name.isEmpty ? "(unnamed rule)" : rule.name)
                        .font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(1)
                    Text(detail).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary).lineLimit(2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Toggle(
                "",
                isOn: Binding(
                    get: { rule.enabled },
                    set: { store.setEnabled($0, for: rule.id) }
                )
            )
            .toggleStyle(BugeyeToggleStyle())
            .labelsHidden()
            .fixedSize()
        }
        .opacity(rule.enabled ? 1 : 0.7)
        .padding(14)
        .cardBackground()
    }

    /// "GET /v1/orders · 404 +300 ms"
    private var detail: String {
        var text = (rule.match.method?.uppercased() ?? "Any") + " " + rule.match.url.value + " · " + rule.outcomeSummary
        if rule.delayMs > 0 { text += " +\(rule.delayMs) ms" }
        return text
    }
}

extension View {
    /// A list row that is only its content: no separator, no fill, 6 pt above and below.
    func listRow() -> some View {
        listRowBackground(Color.clear).listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets(top: Space.s6, leading: Space.gutter, bottom: Space.s6, trailing: Space.gutter))
    }
}
