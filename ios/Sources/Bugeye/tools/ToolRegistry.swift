import SwiftUI

struct ToolForm {
    let fields: [FormField]
    let submitLabel: String
    let submit: @Sendable ([String: String]) async throws -> FormResult
}

struct ToolItem: Identifiable {
    enum Kind {
        case info(secret: Bool, value: @Sendable () async throws -> String?)
        case action(confirm: String?, destructive: Bool, run: @Sendable () async throws -> String?)
        case choice(
            options: [String], note: String?, current: @Sendable () async throws -> String?,
            select: @MainActor @Sendable (String) throws -> Void)
        case form(ToolForm)
        case callAction(
            form: String, matches: @Sendable (CallInfo) async throws -> Bool,
            prefill: @Sendable (CallInfo) async throws -> [String: String])
        case sessionData(contentType: String, data: @Sendable () async throws -> String?)
        case screen(@MainActor (BugeyeScreenScope) -> AnyView)
    }

    let id: String
    let title: String
    /// Nil for call actions and session data, which have no row of their own.
    let section: String?
    let kind: Kind

    init(id: String, title: String, section: String?, kind: Kind) {
        self.id = id
        self.title = title
        self.kind = kind
        let trimmed = section?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.section = section == nil ? nil : (trimmed?.isEmpty == false ? trimmed : ToolRegistry.defaultSection)
    }
}

struct ToolSection: Identifiable {
    let title: String
    let items: [ToolItem]
    let icon: BugeyeIcon?

    var id: String { title }
}

/// Custom tools in registration order. Safe from any thread; the published lists are main-thread state.
final class ToolRegistry: ObservableObject {
    static let shared = ToolRegistry()
    static let defaultSection = "App"

    @Published private(set) var items: [ToolItem] = []
    @Published private(set) var sections: [ToolSection] = []

    private let lock = NSLock()
    private var stored: [ToolItem] = []
    /// Sections in the order they first appeared; one leaves when its last item does.
    private var sectionOrder: [String] = []
    private var icons: [String: BugeyeIcon] = [:]

    /// `^[a-z0-9][a-z0-9._-]{0,63}$`, also used for form field keys.
    static func isValidId(_ id: String) -> Bool {
        let bytes = Array(id.utf8)
        guard let first = bytes.first, bytes.count <= 64, isLowerOrDigit(first) else { return false }
        return bytes.dropFirst().allSatisfy { isLowerOrDigit($0) || $0 == 0x2E || $0 == 0x5F || $0 == 0x2D }
    }

    private static func isLowerOrDigit(_ byte: UInt8) -> Bool {
        (0x61...0x7A).contains(byte) || (0x30...0x39).contains(byte)
    }

    /// Replaces an item with the same id in place. An invalid id is logged and ignored.
    @discardableResult
    func register(_ item: ToolItem) -> Bool {
        guard Self.isValidId(item.id) else {
            NSLog("%@", "Bugeye: ignored the tool \"\(item.id)\": ids match ^[a-z0-9][a-z0-9._-]{0,63}$")
            return false
        }
        let item = Self.withValidFields(item)
        lock.lock()
        if let index = stored.firstIndex(where: { $0.id == item.id }) {
            stored[index] = item
        } else {
            stored.append(item)
        }
        if let section = item.section, !sectionOrder.contains(section) { sectionOrder.append(section) }
        dropEmptySections()
        lock.unlock()
        publish()
        return true
    }

    /// Sets or clears (nil) a section's icon. It doesn't create the section. A blank title is logged and ignored.
    func setIcon(_ icon: BugeyeIcon?, for title: String) {
        guard !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            NSLog("%@", "Bugeye: ignored registerSection: the title is blank")
            return
        }
        lock.lock()
        icons[title] = icon
        lock.unlock()
        publish()
    }

    func unregister(_ id: String) {
        lock.lock()
        let count = stored.count
        stored.removeAll { $0.id == id }
        let removed = stored.count != count
        dropEmptySections()
        lock.unlock()
        if removed { publish() }
    }

    /// Any thread.
    var all: [ToolItem] {
        lock.lock()
        defer { lock.unlock() }
        return stored
    }

    /// Any thread.
    func item(_ id: String) -> ToolItem? { all.first { $0.id == id } }

    func removeAll() {
        lock.lock()
        stored = []
        sectionOrder = []
        icons = [:]
        lock.unlock()
        publish()
    }

    /// Drops a form field whose key is invalid or repeated, with a logged warning; the form stays.
    private static func withValidFields(_ item: ToolItem) -> ToolItem {
        guard case .form(let form) = item.kind else { return item }
        var keys = Set<String>()
        let fields = form.fields.filter { field in
            let problem =
                !isValidId(field.key) ? "is not valid" : (keys.insert(field.key).inserted ? nil : "is repeated")
            if let problem {
                NSLog("%@", "Bugeye: dropped the field \"\(field.key)\" of the form \"\(item.id)\": its key \(problem)")
            }
            return problem == nil
        }
        guard fields.count != form.fields.count else { return item }
        return ToolItem(
            id: item.id, title: item.title, section: item.section,
            kind: .form(ToolForm(fields: fields, submitLabel: form.submitLabel, submit: form.submit)))
    }

    /// Under the lock.
    private func dropEmptySections() {
        let used = Set(stored.compactMap(\.section))
        sectionOrder.removeAll { !used.contains($0) }
    }

    // Reads the latest state on main, so an older hop never overwrites a newer one.
    private func publish() {
        let apply = { [self] in
            lock.lock()
            let items = stored
            let order = sectionOrder
            let icons = icons
            lock.unlock()
            self.items = items
            sections = order.map { title in
                ToolSection(title: title, items: items.filter { $0.section == title }, icon: icons[title])
            }
        }
        if Thread.isMainThread { apply() } else { DispatchQueue.main.async(execute: apply) }
    }
}
