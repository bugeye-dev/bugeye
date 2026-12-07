import SwiftUI

struct PreferencesView: View {
    @StateObject private var store: PreferencesStore
    @State private var query = ""
    @State private var revealed: Set<String> = []
    @State private var editing: Editing?
    @State private var confirmingClear = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    struct Editing: Equatable {
        let id: String
        var input: String
        var error: String?
    }

    init(store: @autoclosure @escaping () -> PreferencesStore = PreferencesStore.app(), editing: Editing? = nil) {
        _store = StateObject(wrappedValue: store())
        _editing = State(initialValue: editing)
        if let editing { _revealed = State(initialValue: [editing.id]) }
    }

    private var filtered: [PreferenceEntry] {
        let trimmed = query.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty else { return store.entries }
        return store.entries.filter { $0.title.localizedCaseInsensitiveContains(trimmed) }
    }

    var body: some View {
        VStack(spacing: 0) {
            if store.isReadable {
                SearchField(text: $query, placeholder: "Search key").padding(.horizontal, Space.gutter)
            }
            if !store.isReadable {
                EmptyState(
                    systemImage: HubTool.preferences.symbol, title: "No preferences",
                    message: "The app's UserDefaults could not be read.")
            } else if filtered.isEmpty {
                EmptyState(
                    systemImage: HubTool.preferences.symbol,
                    title: store.entries.isEmpty ? "No stored values" : "No key matches",
                    message: store.entries.isEmpty ? "Nothing has been saved yet." : "Try a shorter search.")
            } else {
                ScrollView {
                    ListCard {
                        DividedRows(data: filtered) { entry in row(entry) }
                    }
                    .padding(.horizontal, Space.gutter).padding(.vertical, Space.s12)
                }
                .dismissesKeyboardOnScroll()
            }
        }
        .bugeyeScreen(
            title: "Preferences",
            subtitle: "\(filtered.count) of \(counted(store.entries.count, "entry", many: "entries")) · live"
        ) {
            BugeyeButton(title: "Clear all", symbol: "trash", kind: .ghost, small: true) { confirmingClear = true }
                .disabled(store.entries.isEmpty)
        }
        .alert("Clear all stored values?", isPresented: $confirmingClear) {
            Button("Clear all", role: .destructive) {
                editing = nil
                store.clearAll()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(
                "Deletes all \(counted(store.entries.count, "entry", many: "entries")), including any tokens or session data. There is no undo."
            )
        }
    }

    // MARK: Rows

    /// Tap a row to reveal or expand it; Edit and Delete show once it is open.
    private func row(_ entry: PreferenceEntry) -> some View {
        let open = revealed.contains(entry.id)
        let masked = entry.isSecret && !open
        return VStack(alignment: .leading, spacing: Space.s12) {
            Button {
                Disclosure.toggle(children: 1, reduced: reduceMotion) {
                    if open {
                        revealed.remove(entry.id)
                        if editing?.id == entry.id { editing = nil }
                    } else {
                        revealed.insert(entry.id)
                    }
                }
            } label: {
                HStack(alignment: .top, spacing: Space.s12) {
                    VStack(alignment: .leading, spacing: Space.s2) {
                        Text(entry.title).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                            .lineLimit(open ? nil : 1).truncationMode(.middle)
                        Text(masked ? "•••••••• (tap to reveal)" : subtitle(entry, open: open))
                            .font(.bugeye(.mono)).foregroundColor(BugeyeTheme.textSecondary)
                            .lineLimit(open ? nil : 1)
                    }
                    Spacer(minLength: 0)
                    Tag(text: entry.type.label)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("bugeye.pref.\(entry.title)")

            if open {
                Group {
                    if !entry.type.isEditable, !entry.text.isEmpty {
                        CodeBlock(text: AttributedString(entry.text))
                    }
                    if let editing, editing.id == entry.id {
                        editor(entry, editing: editing)
                    } else {
                        actions(entry)
                    }
                }
                .transition(.unfold(reduced: reduceMotion))
            }
        }
        .padding(.horizontal, Space.s16).padding(.vertical, Space.s12)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func subtitle(_ entry: PreferenceEntry, open: Bool) -> String {
        if entry.type == .string, entry.text.isEmpty { return "\"\"" }
        return open && entry.type.isEditable ? entry.text : entry.summary
    }

    private func actions(_ entry: PreferenceEntry) -> some View {
        HStack(spacing: Space.s8) {
            if entry.type.isEditable {
                BugeyeButton(title: "Edit", symbol: "pencil", kind: .ghost, small: true) {
                    withAnimation(Motion.respecting(reduceMotion, Motion.spatial)) {
                        editing = Editing(id: entry.id, input: entry.text)
                    }
                }
            }
            BugeyeButton(title: "Delete", symbol: "trash", kind: .ghost, small: true) {
                revealed.remove(entry.id)
                store.delete(entry)
            }
        }
    }

    // MARK: Editing

    private func editor(_ entry: PreferenceEntry, editing: Editing) -> some View {
        let input = Binding(
            get: { self.editing?.input ?? "" },
            set: { self.editing = Editing(id: entry.id, input: $0) })
        return VStack(alignment: .leading, spacing: Space.s12) {
            FieldGroup(label: fieldLabel(entry.type), accessory: { EmptyView() }) {
                if entry.type == .bool {
                    Pills(
                        items: [.init(value: "true", title: "true"), .init(value: "false", title: "false")],
                        selection: input)
                } else {
                    field(entry.type, text: input)
                }
            }
            if let error = editing.error {
                Text(error).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.dangerText)
                    .accessibilityIdentifier("bugeye.pref.error")
            }
            HStack(spacing: Space.s8) {
                BugeyeButton(title: "Save", small: true, identifier: "bugeye.pref.save") { save(entry) }
                BugeyeButton(title: "Cancel", kind: .ghost, small: true) {
                    withAnimation(Motion.respecting(reduceMotion, Motion.spatial)) { self.editing = nil }
                }
            }
        }
    }

    private func field(_ type: PreferenceType, text: Binding<String>) -> some View {
        Group {
            if type == .string {
                TextField("", text: text, axis: .vertical).lineLimit(1...6)
            } else {
                TextField("", text: text)
            }
        }
        .placeholder(shown: text.wrappedValue.isEmpty, text: type.label)
        .font(.bugeye(.mono))
        .foregroundColor(BugeyeTheme.textPrimary)
        .tint(BugeyeTheme.accentText)
        .autocapitalization(.none)
        .disableAutocorrection(true)
        .keyboardType(type == .string ? .default : .numbersAndPunctuation)
        .padding(.horizontal, Space.s12).padding(.vertical, Space.s12).frame(minHeight: 44)
        .background(BugeyeTheme.canvas, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
        .accessibilityIdentifier("bugeye.pref.field")
    }

    private func fieldLabel(_ type: PreferenceType) -> String {
        switch type {
        case .bool: return "Bool"
        case .date: return "Date, ISO 8601 in UTC"
        default: return type.label
        }
    }

    private func save(_ entry: PreferenceEntry) {
        guard let current = editing else { return }
        if let error = store.save(entry, input: current.input) {
            editing?.error = error
        } else {
            withAnimation(Motion.respecting(reduceMotion, Motion.spatial)) { editing = nil }
        }
    }
}
