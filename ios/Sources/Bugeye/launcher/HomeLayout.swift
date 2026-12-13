import Foundation

/// The order and visibility of Home's boxes. Ids are tool ids (`network`) and `section:<title>` for Your tools.
struct HomeLayout: Equatable {
    static let sectionPrefix = "section:"

    var order: [String] = []
    var hidden: [String] = []

    static func sectionId(_ title: String) -> String { sectionPrefix + title }

    static func isSection(_ id: String) -> Bool { id.hasPrefix(sectionPrefix) }

    var isDefault: Bool { order.isEmpty && hidden.isEmpty }

    /// Every known id once: the saved order first, then anything new in its default place.
    func arranged(_ defaults: [String]) -> [String] {
        let known = Set(defaults)
        var seen = Set<String>()
        var out = order.filter { known.contains($0) && seen.insert($0).inserted }
        out += defaults.filter { seen.insert($0).inserted }
        return out
    }

    func shown(_ defaults: [String]) -> [String] {
        let off = Set(hidden)
        return arranged(defaults).filter { !off.contains($0) }
    }

    func hiddenIds(_ defaults: [String]) -> [String] {
        let off = Set(hidden)
        return arranged(defaults).filter { off.contains($0) }
    }

    /// The same layout with every known id written out and unknown ids dropped, ready to save.
    func resolved(_ defaults: [String]) -> HomeLayout {
        HomeLayout(order: arranged(defaults), hidden: hiddenIds(defaults))
    }

    /// Drops `id` on `target`: into its slot, so a box dragged down lands after it and one dragged up lands before.
    /// Boxes only move inside their own group.
    func moving(_ id: String, onto target: String, in defaults: [String]) -> HomeLayout {
        var full = resolved(defaults)
        guard id != target, Self.isSection(id) == Self.isSection(target),
            let from = full.order.firstIndex(of: id), let to = full.order.firstIndex(of: target)
        else { return self }
        full.order.remove(at: from)
        full.order.insert(id, at: to)
        return full
    }

    /// One step up (-1) or down (1) among the shown boxes of its group; nil at either end.
    func moving(_ id: String, by step: Int, in defaults: [String]) -> HomeLayout? {
        let group = shown(defaults).filter { Self.isSection($0) == Self.isSection(id) }
        guard let at = group.firstIndex(of: id), group.indices.contains(at + step) else { return nil }
        var full = resolved(defaults)
        full.order.remove(at: full.order.firstIndex(of: id)!)
        let neighbour = group[at + step]
        let index = full.order.firstIndex(of: neighbour)!
        full.order.insert(id, at: step < 0 ? index : index + 1)
        return full
    }

    func hiding(_ id: String, in defaults: [String]) -> HomeLayout {
        var full = resolved(defaults)
        guard full.order.contains(id), !full.hidden.contains(id) else { return self }
        full.hidden.append(id)
        return full
    }

    /// A restored box goes to the end of its group.
    func restoring(_ id: String, in defaults: [String]) -> HomeLayout {
        var full = resolved(defaults)
        guard full.hidden.contains(id) else { return self }
        full.hidden.removeAll { $0 == id }
        full.order.removeAll { $0 == id }
        full.order.append(id)
        return full
    }
}

/// `home-layout.json`: the layout on disk.
struct HomeLayoutDocument: Codable, ReportsUnderstanding {
    var order: [String]
    var hidden: [String]
    private(set) var isFullyUnderstood = true

    private enum Keys: String, CodingKey { case order, hidden }

    init(_ layout: HomeLayout) {
        order = layout.order
        hidden = layout.hidden
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        isFullyUnderstood = !decoder.hasUnknownKey(besides: ["order", "hidden"])
        func strings(_ key: Keys) throws -> [String] {
            try c.decode([JSONValue].self, forKey: key).compactMap {
                if case .string(let id) = $0 { return id }
                return nil
            }
        }
        order = try strings(.order)
        hidden = try strings(.hidden)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(order, forKey: .order)
        try c.encode(hidden, forKey: .hidden)
    }

    var layout: HomeLayout { HomeLayout(order: order, hidden: hidden) }
}

/// Loads Home's layout when the panel opens and saves it when the user is done editing.
final class HomeLayoutStore: ObservableObject {
    static let fileName = "home-layout.json"

    /// A fresh load for each time the panel opens.
    static func openingPanel() -> HomeLayoutStore { HomeLayoutStore(fileURL: BugeyeStorage.fileURL(fileName)) }

    @Published private(set) var layout = HomeLayout()
    @Published private(set) var readOnlyReason: ReadOnlyReason?

    private let file: SpecFile?

    /// Reads on the calling thread, once: the file is tiny and Home needs it for its first frame.
    init(fileURL: URL?) {
        file = fileURL.map { SpecFile(url: $0, format: "bugeye/home-layout") }
        BugeyeStorage.sync {
            if case .loaded(let document)? = file?.readDocument(HomeLayoutDocument.self) {
                layout = document.layout
            }
            readOnlyReason = file?.noticeReason
        }
    }

    func save(_ next: HomeLayout) {
        layout = next
        BugeyeStorage.ioQueue.async { [file] in file?.writeDocument(HomeLayoutDocument(next)) }
        refreshNotice()
    }

    /// Back to the default: the file goes away.
    func reset() {
        layout = HomeLayout()
        BugeyeStorage.ioQueue.async { [file] in file?.remove() }
        refreshNotice()
    }

    private func refreshNotice() {
        BugeyeStorage.ioQueue.async { [self] in
            let reason = file?.noticeReason
            DispatchQueue.main.async { self.readOnlyReason = reason }
        }
    }
}
