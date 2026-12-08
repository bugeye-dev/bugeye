import SwiftUI

extension ToolItem {
    /// `••••` plus the last 4 characters when the value has 8 or more.
    static func secretPreview(_ value: String) -> String {
        value.count >= 8 ? Redactor.mask + String(value.suffix(4)) : Redactor.mask
    }

    var isReadable: Bool {
        switch kind {
        case .info, .choice: return true
        default: return false
        }
    }
}

/// Values read for one open section page: on opening and on refresh.
final class SectionReads: ObservableObject {
    enum Read: Equatable {
        case loading
        case done(ToolCalls.Outcome<String?>)

        var text: String? {
            if case .done(.value(let text)) = self { return text }
            return nil
        }
    }

    @Published private(set) var reads: [String: Read] = [:]
    @Published var selectErrors: [String: String] = [:]
    /// Names this page to `ToolRuns`, which keeps results only while a page shows them.
    let page = UUID()
    private var generations: [String: Int] = [:]

    /// Starts reading `items` at once, before the page appears.
    init(reading items: [ToolItem] = []) { readNew(items) }

    deinit { ToolRuns.shared.close(page) }

    /// Reads every value not read yet.
    func readNew(_ items: [ToolItem]) {
        for item in items where item.isReadable && reads[item.id] == nil { read(item) }
    }

    func refresh(_ items: [ToolItem]) {
        for item in items where item.isReadable { read(item) }
    }

    /// The value shown stays until the new one is in; an older read never overwrites a newer one.
    func read(_ item: ToolItem) {
        let generation = (generations[item.id] ?? 0) + 1
        generations[item.id] = generation
        if reads[item.id] == nil { reads[item.id] = .loading }
        Task { @MainActor [weak self] in
            let outcome = await ToolCalls.read(item)
            guard let self, self.generations[item.id] == generation else { return }
            self.reads[item.id] = .done(outcome)
        }
    }
}

/// One section of the app's own tools, its items in registration order.
struct ToolSectionView: View {
    let title: String
    @ObservedObject private var registry = ToolRegistry.shared
    @ObservedObject private var runs = ToolRuns.shared
    @StateObject private var model: SectionReads
    @StateObject private var copier = Copier()
    @State private var confirming: ToolItem?
    @Environment(\.dynamicTypeSize) private var typeSize

    /// `reads` is for tests, which need the values in before the first frame.
    init(title: String, reads: SectionReads? = nil) {
        self.title = title
        _model = StateObject(
            wrappedValue: reads
                ?? SectionReads(reading: ToolRegistry.shared.sections.first { $0.title == title }?.items ?? []))
    }

    private var items: [ToolItem] { registry.sections.first { $0.title == title }?.items ?? [] }

    var body: some View {
        let items = items
        Group {
            if items.isEmpty {
                EmptyState(
                    systemImage: "wrench.and.screwdriver", title: "No tools here",
                    message: "The app removed this section's tools.")
            } else {
                ScrollView {
                    ListCard {
                        DividedRows(data: items) { row($0) }
                    }
                    .padding(.horizontal, Space.gutter).padding(.vertical, Space.s12)
                }
            }
        }
        .bugeyeScreen(title: title, subtitle: counted(items.count, "tool")) {
            if items.contains(where: \.isReadable) {
                BarButton(symbol: "arrow.clockwise", label: "Refresh", identifier: "bugeye.tools.refresh") {
                    model.refresh(items)
                }
            }
        }
        .onAppear { update(items) }
        .onChange(of: items.map(\.id)) { _ in update(items) }
        .alert(
            confirming.flatMap(\.confirmText) ?? "", isPresented: confirmingShown, presenting: confirming
        ) { item in
            Button("Run", role: item.isDestructive ? .destructive : nil) { start(item) }
            Button("Cancel", role: .cancel) {}
        }
    }

    private var confirmingShown: Binding<Bool> {
        Binding(get: { confirming != nil }, set: { if !$0 { confirming = nil } })
    }

    private func update(_ items: [ToolItem]) {
        runs.show(Set(items.map(\.id)), on: model.page)
        model.readNew(items)
    }

    /// At accessibility sizes a row's control goes under its text, so no title breaks mid-word.
    private var stacked: Bool { typeSize.isAccessibilitySize }

    @ViewBuilder
    private func row(_ item: ToolItem) -> some View {
        switch item.kind {
        case .info(let secret, _): infoRow(item, secret: secret)
        case .action: actionRow(item)
        case .choice(let options, let note, _, let select):
            choiceRow(item, options: options, note: note, select: select)
        case .form:
            NavigationLink {
                ToolFormView(formId: item.id)
            } label: {
                LinkRow(title: item.title)
            }
            .buttonStyle(PressableStyle())
            .accessibilityIdentifier("bugeye.tools.open.\(item.id)")
        case .screen:
            NavigationLink {
                ToolScreenView(id: item.id)
            } label: {
                LinkRow(title: item.title)
            }
            .buttonStyle(PressableStyle())
            .accessibilityIdentifier("bugeye.tools.open.\(item.id)")
        case .callAction, .sessionData: EmptyView()
        }
    }

    // MARK: Info

    private func infoRow(_ item: ToolItem, secret: Bool) -> some View {
        let raw = model.reads[item.id]?.text
        let copy = { if let raw { copier.copy(raw, as: item.id) } }
        return ToolRow(stacked: stacked) {
            VStack(alignment: .leading, spacing: Space.s2) {
                ToolTitle(text: item.title)
                ReadValue(read: model.reads[item.id], secret: secret)
            }
        } trailing: {
            let identifier = "bugeye.tools.copy.\(item.id)"
            Group {
                if stacked {
                    CopyButton(kind: .outline, copied: copier.isCopied(item.id), action: copy)
                        .accessibilityLabel("Copy \(item.title)").accessibilityIdentifier(identifier)
                } else {
                    BarButton(
                        symbol: "doc.on.doc", label: "Copy \(item.title)", identifier: identifier,
                        copied: copier.isCopied(item.id), action: copy
                    )
                    .padding(.vertical, -Space.s8)
                }
            }
            .disabled(raw == nil).opacity(raw == nil ? 0.3 : 1)
        }
    }

    // MARK: Action

    private func actionRow(_ item: ToolItem) -> some View {
        let state = runs.state(item.id)
        return ToolRow(stacked: stacked) {
            VStack(alignment: .leading, spacing: Space.s4) {
                ToolTitle(text: item.title)
                switch state {
                case .running(let since): StillRunning(since: since)
                case .finished(let result): RunResultLine(result: result)
                case nil: EmptyView()
                }
            }
        } trailing: {
            if case .running = state {
                ProgressView().frame(minWidth: Space.touch, minHeight: 32)
                    .accessibilityLabel("Running")
            } else {
                BugeyeButton(title: "Run", kind: .outline, small: true, identifier: "bugeye.tools.run.\(item.id)") {
                    if item.confirmText != nil { confirming = item } else { start(item) }
                }
            }
        }
    }

    private func start(_ item: ToolItem) {
        guard case .action(_, _, let run) = item.kind else { return }
        runs.start(item.id) { await ToolCalls.run(run) }
    }

    // MARK: Choice

    private func choiceRow(
        _ item: ToolItem, options: [String], note: String?,
        select: @escaping @MainActor @Sendable (String) throws -> Void
    ) -> some View {
        let current = model.reads[item.id]?.text
        return Menu {
            ForEach(options, id: \.self) { option in
                Button {
                    choose(option, for: item, select: select)
                } label: {
                    if option == current { Label(option, systemImage: "checkmark") } else { Text(option) }
                }
            }
        } label: {
            ToolRow(stacked: stacked) {
                VStack(alignment: .leading, spacing: Space.s2) {
                    ToolTitle(text: item.title)
                    // Stacked, the chevron follows the value, like a pop-up button.
                    HStack(alignment: .firstTextBaseline, spacing: Space.s8) {
                        ReadValue(read: model.reads[item.id], secret: false)
                        if stacked { chevron }
                    }
                    if let error = model.selectErrors[item.id] {
                        RunResultLine(result: .init(succeeded: false, message: error))
                    }
                    if let note {
                        Text(note).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                            .fixedSize(horizontal: false, vertical: true).padding(.top, Space.s4)
                    }
                }
                .multilineTextAlignment(.leading)
            } trailing: {
                if !stacked { chevron }
            }
            .contentShape(Rectangle())
        }
        .accessibilityIdentifier("bugeye.tools.choice.\(item.id)")
    }

    private var chevron: some View {
        Image(systemName: "chevron.up.chevron.down").font(.bugeye(.supportingStrong))
            .foregroundColor(BugeyeTheme.textSecondary).accessibilityHidden(true)
    }

    private func choose(
        _ option: String, for item: ToolItem, select: @escaping @MainActor @Sendable (String) throws -> Void
    ) {
        Haptics.tick()
        model.selectErrors[item.id] = ToolCalls.select(option, with: select)
        model.read(item)
    }
}

extension ToolItem {
    var confirmText: String? {
        if case .action(let confirm?, _, _) = kind { return confirm }
        return nil
    }

    var isDestructive: Bool {
        if case .action(_, true, _) = kind { return true }
        return false
    }
}

// MARK: Pieces

/// A row's text with a control at the end, or under it when `stacked`.
struct ToolRow<Leading: View, Trailing: View>: View {
    let stacked: Bool
    @ViewBuilder let leading: () -> Leading
    @ViewBuilder let trailing: () -> Trailing

    var body: some View {
        Group {
            if stacked {
                VStack(alignment: .leading, spacing: Space.s8) {
                    leading()
                    trailing()
                }
            } else {
                HStack(alignment: .center, spacing: Space.s12) {
                    leading().frame(maxWidth: .infinity, alignment: .leading)
                    trailing()
                }
            }
        }
        .padding(.horizontal, Space.s16).padding(.vertical, Space.s12)
        .frame(maxWidth: .infinity, minHeight: Space.touch, alignment: .leading)
    }
}

/// A row that opens a page of its own.
struct LinkRow: View {
    let title: String

    var body: some View {
        HStack(spacing: Space.s12) {
            ToolTitle(text: title)
            Spacer(minLength: 0)
            Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold))
                .foregroundColor(BugeyeTheme.textTertiary).accessibilityHidden(true)
        }
        .padding(.horizontal, Space.s16).padding(.vertical, Space.s12)
        .frame(maxWidth: .infinity, minHeight: Space.touch, alignment: .leading)
        .contentShape(Rectangle())
    }
}

struct ToolTitle: View {
    let text: String

    var body: some View {
        Text(text).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// An info value or a choice's current option, or why there is none.
private struct ReadValue: View {
    let read: SectionReads.Read?
    let secret: Bool
    /// The mono role's size, grown with Dynamic Type like the text around it.
    @ScaledMetric(relativeTo: .footnote) private var monoSize = TypeRole.mono.size

    var body: some View {
        switch read {
        case nil, .loading?: Reading()
        case .done(.value(nil))?: quiet("—")
        case .done(.value(let text?))?:
            quiet(secret ? ToolItem.secretPreview(text) : text, mono: true)
        case .done(.timedOut)?: failure("Timed out")
        case .done(.failed(let message))?: failure(message)
        }
    }

    private func quiet(_ text: String, mono: Bool = false) -> some View {
        let font = mono ? .system(size: monoSize, design: .monospaced).leading(.standard) : Font.bugeye(.supporting)
        return Text(text).font(font).foregroundColor(BugeyeTheme.textSecondary)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func failure(_ text: String) -> some View {
        Text(text).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.dangerText)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// Blank for the first 300 ms, so a fast read never flashes a loading line.
private struct Reading: View {
    @State private var shown = false

    var body: some View {
        Text("Reading…").font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textTertiary)
            .opacity(shown ? 1 : 0)
            .task {
                try? await Task.sleep(nanoseconds: 300_000_000)
                shown = true
            }
    }
}

/// "Still running…" once a run passes 30 s.
struct StillRunning: View {
    let since: Date

    var body: some View {
        TimelineView(.periodic(from: Date(), by: 1)) { context in
            if context.date.timeIntervalSince(since) >= ToolCalls.slowAfter {
                Text("Still running…").font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
            }
        }
    }
}

/// The text an action or form returned, in success or error style.
struct RunResultLine: View {
    let result: ToolCalls.RunResult
    var role = TypeRole.supporting

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Space.s6) {
            Image(systemName: result.succeeded ? "checkmark.circle.fill" : "exclamationmark.circle.fill")
                .accessibilityHidden(true)
            Text(result.message).fixedSize(horizontal: false, vertical: true)
        }
        .font(.bugeye(role))
        .foregroundColor(result.succeeded ? BugeyeTheme.successText : BugeyeTheme.dangerText)
        .accessibilityElement(children: .combine)
    }
}
