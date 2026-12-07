import Foundation

enum HubTool: String, CaseIterable {
    // Declaration order is the default order: the first four are the default tiles.
    case network, mocks, activity, preferences, links, flags, performance, webviews, launch, connectivity, liveEvents
}

/// Which four tools get a large tile. Counts persist; the tiles re-rank only when the panel opens.
struct ToolRanking: Equatable {
    static let threshold = 20
    static let margin = 1.2
    static let tileCount = 4

    private(set) var counts: [HubTool: Int] = [:]
    private(set) var top = Array(HubTool.allCases.prefix(tileCount))

    var others: [HubTool] { HubTool.allCases.filter { !top.contains($0) } }

    init(counts: [HubTool: Int] = [:], top: [HubTool]? = nil) {
        self.counts = counts
        if let top, top.count == Self.tileCount { self.top = top }
    }

    mutating func recordOpen(_ tool: HubTool) { counts[tool, default: 0] += 1 }

    /// Below 20 opens the defaults stay. After that an outsider replaces the weakest tile only if it beats it by 20 %.
    mutating func rerank() {
        guard counts.values.reduce(0, +) >= Self.threshold else {
            top = Array(HubTool.allCases.prefix(Self.tileCount))
            return
        }
        func count(_ tool: HubTool) -> Int { counts[tool] ?? 0 }
        let order = HubTool.allCases
        var kept = top
        let outsiders = order.filter { !kept.contains($0) }.sorted { count($0) > count($1) }
        for outsider in outsiders {
            guard let weakest = kept.min(by: { count($0) < count($1) }) else { break }
            if Double(count(outsider)) >= Self.margin * Double(count(weakest)), count(outsider) > count(weakest) {
                kept[kept.firstIndex(of: weakest)!] = outsider
            }
        }
        top = kept.sorted {
            count($0) != count($1) ? count($0) > count($1) : order.firstIndex(of: $0)! < order.firstIndex(of: $1)!
        }
    }
}

/// Keeps the ranking across launches, in Bugeye's own defaults suite.
final class ToolRankingStore: ObservableObject {
    /// A fresh load for each time the panel opens.
    static func openingPanel() -> ToolRankingStore {
        ToolRankingStore(defaults: UserDefaults(suiteName: "dev.bugeye.hub") ?? .standard)
    }

    private let defaults: UserDefaults
    @Published private(set) var ranking: ToolRanking

    /// Loads and re-ranks: build it once when the panel opens.
    init(defaults: UserDefaults) {
        self.defaults = defaults
        let raw = defaults.dictionary(forKey: "opens") as? [String: Int] ?? [:]
        let counts = Dictionary(
            uniqueKeysWithValues: raw.compactMap { key, value in HubTool(rawValue: key).map { ($0, value) } })
        let top = (defaults.stringArray(forKey: "top") ?? []).compactMap(HubTool.init(rawValue:))
        var ranking = ToolRanking(counts: counts, top: top)
        ranking.rerank()
        self.ranking = ranking
        persist()
    }

    func recordOpen(_ tool: HubTool) {
        var next = ranking
        next.recordOpen(tool)
        ranking = next
        persist()
    }

    private func persist() {
        defaults.set(
            Dictionary(uniqueKeysWithValues: ranking.counts.map { ($0.key.rawValue, $0.value) }), forKey: "opens")
        defaults.set(ranking.top.map(\.rawValue), forKey: "top")
    }
}
