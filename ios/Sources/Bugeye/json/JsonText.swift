import SwiftUI
import UIKit

/// JetBrains Mono at one text size, with the line height and indent that go with it.
struct JsonMetrics: Equatable {
    let size: CGFloat
    let uiFont: UIFont
    let font: Font
    /// One character's width.
    let advance: CGFloat
    /// Added between lines so they sit 1.5 times the size apart.
    let lineSpacing: CGFloat

    var indent: CGFloat { advance * 2 }

    static func == (lhs: JsonMetrics, rhs: JsonMetrics) -> Bool { lhs.size == rhs.size }

    private init(size: CGFloat) {
        let custom = BugeyeFont.isCodeAvailable ? UIFont(name: BugeyeFont.codePostScriptName, size: size) : nil
        let uiFont = custom ?? .monospacedSystemFont(ofSize: size, weight: .regular)
        self.size = size
        self.uiFont = uiFont
        font = Font(uiFont)
        advance = ("0" as NSString).size(withAttributes: [.font: uiFont]).width
        lineSpacing = max(0, size * 1.5 - uiFont.lineHeight)
    }

    @MainActor private static var made: [CGFloat: JsonMetrics] = [:]

    @MainActor static func at(_ size: CGFloat) -> JsonMetrics {
        if let metrics = made[size] { return metrics }
        let metrics = JsonMetrics(size: size)
        made[size] = metrics
        return metrics
    }

    static func color(_ token: JsonToken?, json: Bool) -> Color {
        switch token {
        case .key: return BugeyeTheme.codeKey
        case .string: return BugeyeTheme.codeString
        case .number: return BugeyeTheme.codeNumber
        case .literal: return BugeyeTheme.codeLiteral
        case nil: return json ? BugeyeTheme.codePunctuation : BugeyeTheme.textPrimary
        }
    }
}

/// One row of a document: its text after the indent, with a hairline for each level it sits in.
struct JsonRow: View, Equatable {
    let document: JsonDocument
    let row: Int
    let metrics: JsonMetrics
    /// The deepest indent drawn, so narrow screens keep room for the text.
    let levels: Int
    /// Find matches in this row, and the current one if it is here.
    var marks: [Range<Int>] = []
    var current: Range<Int>?

    @Environment(\.displayScale) private var displayScale

    static func == (lhs: JsonRow, rhs: JsonRow) -> Bool {
        lhs.document === rhs.document && lhs.row == rhs.row && lhs.metrics == rhs.metrics && lhs.levels == rhs.levels
            && lhs.marks == rhs.marks && lhs.current == rhs.current
    }

    var body: some View {
        let depth = min(Int(document.rowDepths[row]), levels)
        Text(attributed)
            .font(metrics.font)
            .lineSpacing(metrics.lineSpacing)
            .textSelection(.enabled)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, CGFloat(depth) * metrics.indent)
            .padding(.vertical, metrics.lineSpacing / 2)
            .background {
                if depth > 0, document.isJSON {
                    IndentGuides(depth: depth, metrics: metrics, width: 1 / max(displayScale, 1))
                        .fill(BugeyeTheme.borderStrong.opacity(0.5))
                }
            }
    }

    private var attributed: AttributedString {
        let runs = document.runs(row: row)
        guard !runs.isEmpty else { return AttributedString(" ") }
        var result = AttributedString()
        for run in runs {
            var cuts = marks.flatMap { [$0.lowerBound, $0.upperBound] }
                .filter { $0 > run.range.lowerBound && $0 < run.range.upperBound }
            cuts.append(run.range.upperBound)
            var cursor = run.range.lowerBound
            for cut in cuts.sorted() where cut > cursor {
                result += piece(cursor..<cut, token: run.token)
                cursor = cut
            }
        }
        return result
    }

    private func piece(_ range: Range<Int>, token: JsonToken?) -> AttributedString {
        var piece = AttributedString(String(decoding: document.bytes[range], as: UTF8.self))
        piece.foregroundColor = JsonMetrics.color(token, json: document.isJSON)
        if let current, current.contains(range.lowerBound) {
            piece.backgroundColor = BugeyeTheme.accent.opacity(0.35)
        } else if marks.contains(where: { $0.contains(range.lowerBound) }) {
            piece.backgroundColor = BugeyeTheme.accentSubtle
        }
        return piece
    }
}

/// A hairline per level, centred under the first character of the line that opened it.
struct IndentGuides: Shape {
    let depth: Int
    let metrics: JsonMetrics
    let width: CGFloat

    func path(in rect: CGRect) -> Path {
        var path = Path()
        for level in 0..<depth {
            let x = CGFloat(level) * metrics.indent + (metrics.advance - width) / 2
            path.addRect(CGRect(x: x, y: rect.minY, width: width, height: rect.height))
        }
        return path
    }
}

/// A document's rows, built lazily as they scroll into view.
struct JsonRows: View {
    let document: JsonDocument
    var maxRows: Int?
    var matches: JsonMatches?
    var current: Int?

    @ScaledMetric(relativeTo: .footnote) private var size: CGFloat = 13
    @State private var width: CGFloat = 0

    var body: some View {
        let metrics = JsonMetrics.at(size)
        let count = min(document.rowCount, maxRows ?? .max)
        // Keep about 24 characters of room for the text however deep the nesting goes.
        let levels = width > 0 ? max(1, Int((width - metrics.advance * 24) / metrics.indent)) : 12
        LazyVStack(alignment: .leading, spacing: 0) {
            ForEach(0..<count, id: \.self) { row in
                let marks = matches?.marks(
                    from: Int(document.rowStarts[row]), to: Int(document.rowEnds[row]), current: current)
                JsonRow(
                    document: document, row: row, metrics: metrics, levels: levels, marks: marks?.all ?? [],
                    current: marks?.current
                )
                .equatable()
                .id(JsonRowID(row: row))
            }
        }
        // Lazy stacks have no baseline of their own, so give labels beside the JSON its first line.
        .alignmentGuide(.firstTextBaseline) { _ in metrics.lineSpacing / 2 + metrics.uiFont.ascender }
        .background(
            GeometryReader { proxy in Color.clear.preference(key: JsonWidthKey.self, value: proxy.size.width) }
        )
        .onPreferenceChange(JsonWidthKey.self) { width = $0 }
    }
}

/// Scroll target for a row, distinct from any other id on the screen.
struct JsonRowID: Hashable {
    let row: Int
}

private struct JsonWidthKey: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}

extension JsonDocument {
    /// Cached, or small enough to build on the spot; nil means `load` it.
    static func ready(_ text: String, source: Source = .raw, key: String? = nil) -> JsonDocument? {
        let small = text.utf8.count <= instantBytes
        let cacheKey = key ?? (small ? "\(source)|\(text)" : nil)
        if let cacheKey, let document = cached(cacheKey), document.isFor(text) { return document }
        guard small else { return nil }
        let document = make(text, source: source)
        if let cacheKey { store(document, for: cacheKey) }
        return document
    }

    /// Builds off the main thread and caches the result.
    static func load(_ text: String, source: Source = .raw, key: String? = nil) async -> JsonDocument {
        let document = await Task.detached(priority: .userInitiated) { make(text, source: source) }.value
        if let key { store(document, for: key) }
        return document
    }
}

/// JSON, or any text, in the shared look: the well, the rows and the quiet note.
struct JsonText: View {
    let text: String
    var source: JsonDocument.Source = .raw
    var maxRows: Int?
    /// Off for inline values that sit straight on a card.
    var well = true
    var cacheKey: String?

    @State private var loaded: JsonDocument?
    @State private var slow = false

    private var document: JsonDocument? {
        if let loaded, loaded.isFor(text) { return loaded }
        return JsonDocument.ready(text, source: source, key: cacheKey)
    }

    var body: some View {
        let document = document
        VStack(alignment: .leading, spacing: Space.s8) {
            if let note = document?.note { JsonNote(text: note) }
            Group {
                if let document {
                    JsonRows(document: document, maxRows: maxRows)
                } else {
                    JsonLoading(slow: slow)
                }
            }
            .modifier(JsonWell(enabled: well))
        }
        .task(id: text) {
            guard document == nil else { return }
            slow = false
            let timer = Task { @MainActor in
                try? await Task.sleep(nanoseconds: JsonLoading.delay)
                if !Task.isCancelled { slow = true }
            }
            loaded = await JsonDocument.load(text, source: source, key: cacheKey)
            timer.cancel()
            slow = false
        }
    }
}

struct JsonNote: View {
    let text: String

    var body: some View {
        Text(text).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
    }
}

/// The well before the text is ready: empty, then the shimmer once the wait passes 50 ms.
struct JsonLoading: View {
    let slow: Bool

    static let delay: UInt64 = 50_000_000

    var body: some View {
        RoundedRectangle(cornerRadius: Radius.sm, style: .continuous)
            .fill(BugeyeTheme.subtle)
            .frame(height: 96)
            .modifier(Shimmer(active: slow, label: "Loading"))
    }
}

struct JsonWell: ViewModifier {
    let enabled: Bool

    func body(content: Content) -> some View {
        if enabled {
            content
                .padding(Space.s12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(BugeyeTheme.subtle, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
        } else {
            content
        }
    }
}
