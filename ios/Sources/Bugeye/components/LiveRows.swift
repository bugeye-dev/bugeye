import Combine
import SwiftUI

/// Whether a live list follows its newest rows or holds still where the user is reading.
enum LiveHold<ID: Hashable>: Equatable {
    case live
    /// The newest row the user had on leaving the top; nil when the list was empty.
    case held(newest: ID?)
}

enum LiveWindow {
    /// Bursts reach the screen at most about four times a second.
    static let interval: TimeInterval = 0.25
    /// A batch bigger than this is inserted without animation; the pill carries the news.
    static let burst = 5

    /// The rows to show, and how many arrived above them while the list was held.
    static func slice<Row: Identifiable>(_ rows: [Row], hold: LiveHold<Row.ID>) -> (rows: [Row], newCount: Int) {
        guard case .held(let newest) = hold else { return (rows, 0) }
        guard let newest else { return ([], rows.count) }
        guard let index = rows.firstIndex(where: { $0.id == newest }) else { return (rows, 0) }
        return (Array(rows[index...]), index)
    }

    /// How many rows sit above `previous`, the newest row of the last list.
    static func arrived<Row: Identifiable>(_ rows: [Row], since previous: Row.ID?) -> Int {
        guard let previous else { return rows.count }
        return rows.firstIndex { $0.id == previous } ?? rows.count
    }
}

/// A list's rows, passed on at most four times a second.
final class LiveFeed<Row: Identifiable>: ObservableObject {
    @Published private(set) var rows: [Row]
    /// How many rows came with the last update.
    private(set) var batch = 0
    private var subscription: AnyCancellable?

    convenience init(_ source: Published<[Row]>.Publisher, current: [Row]) {
        self.init(source.eraseToAnyPublisher(), current: current)
    }

    /// `source` replays its current value first, as a `@Published` does; that one is skipped.
    init(_ source: AnyPublisher<[Row], Never>, current: [Row], interval: TimeInterval = LiveWindow.interval) {
        rows = current
        subscription =
            source
            .dropFirst()
            .throttle(for: .seconds(interval), scheduler: DispatchQueue.main, latest: true)
            .sink { [weak self] latest in
                guard let self else { return }
                batch = LiveWindow.arrived(latest, since: rows.first?.id)
                rows = latest
            }
    }
}

private struct TopOffset: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}

/// Whether a scroll view is at its top. iOS 26 stopped updating the geometry preference on scroll.
private struct TopWatcher: ViewModifier {
    let onChange: (Bool) -> Void

    func body(content: Content) -> some View {
        if #available(iOS 18, *) {
            content.onScrollGeometryChange(for: Bool.self) {
                $0.contentOffset.y + $0.contentInsets.top < 8
            } action: {
                onChange($1)
            }
        } else {
            content.onPreferenceChange(TopOffset.self) { onChange($0 > -8) }
        }
    }
}

/// A scrolling live list. At the top, new rows appear in place; scrolled down, the list holds still and a pill
/// says how many arrived.
struct LiveScroll<Row: Identifiable, Content: View>: View {
    let rows: [Row]
    var batch = 0
    @ViewBuilder let content: ([Row]) -> Content

    @State private var hold = LiveHold<Row.ID>.live
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static var space: String { "bugeye.liveScroll" }
    private static var top: String { "bugeye.liveScroll.top" }

    var body: some View {
        let window = LiveWindow.slice(rows, hold: hold)
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    Color.clear.frame(height: 0).id(Self.top)
                        .background(
                            GeometryReader { geometry in
                                Color.clear.preference(
                                    key: TopOffset.self, value: geometry.frame(in: .named(Self.space)).minY)
                            })
                    content(window.rows)
                        .environment(\.liveRowsAnimate, batch <= LiveWindow.burst)
                }
                .animation(insertAnimation, value: window.rows.map(\.id))
            }
            .coordinateSpace(name: Self.space)
            .modifier(TopWatcher(onChange: atTopChanged))
            .dismissesKeyboardOnScroll()
            .overlay(alignment: .top) {
                if window.newCount > 0 {
                    NewRowsPill(count: window.newCount) {
                        if reduceMotion {
                            proxy.scrollTo(Self.top, anchor: .top)
                        } else {
                            withAnimation(Motion.spatial) { proxy.scrollTo(Self.top, anchor: .top) }
                        }
                    }
                    .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
                }
            }
            .animation(Motion.respecting(reduceMotion, Motion.spatial), value: window.newCount > 0)
        }
    }

    private func atTopChanged(_ atTop: Bool) {
        if atTop {
            if hold != .live { hold = .live }
        } else if hold == .live {
            hold = .held(newest: rows.first?.id)
        }
    }

    /// The rows below move with the fold; under Reduce Motion they jump and the new row only fades.
    private var insertAnimation: Animation? {
        if batch > LiveWindow.burst || reduceMotion { return nil }
        return Motion.fold
    }
}

private struct LiveRowsAnimate: EnvironmentKey {
    static let defaultValue = true
}

extension EnvironmentValues {
    fileprivate var liveRowsAnimate: Bool {
        get { self[LiveRowsAnimate.self] }
        set { self[LiveRowsAnimate.self] = newValue }
    }
}

extension View {
    /// For a row of a `LiveScroll`: it folds open as it fades in, only fades under Reduce Motion,
    /// and appears at once in a burst.
    func liveRowTransition() -> some View { modifier(LiveRowTransition()) }
}

private struct LiveRowTransition: ViewModifier {
    @Environment(\.liveRowsAnimate) private var animates
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content.transition(transition)
    }

    private var transition: AnyTransition {
        guard animates else { return .identity }
        let fade = AnyTransition.opacity.animation(Motion.foldFade)
        guard !reduceMotion else { return fade }
        let fold = AnyTransition.modifier(active: Fold(progress: 0), identity: Fold(progress: 1))
        return .asymmetric(insertion: fold.animation(Motion.fold).combined(with: fade), removal: .opacity)
    }
}

/// Shows the top `progress` of its content, so a row can open from nothing.
private struct Fold: ViewModifier, Animatable {
    var progress: CGFloat

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func body(content: Content) -> some View {
        FoldLayout(progress: progress) { content }.clipped()
    }
}

private struct FoldLayout: Layout {
    let progress: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let child = subviews.first else { return .zero }
        let size = child.sizeThatFits(proposal)
        return CGSize(width: size.width, height: size.height * max(0, progress))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews.first?.place(at: bounds.origin, anchor: .topLeading, proposal: proposal)
    }
}

/// "↑ 3 new": the way back to the newest rows.
struct NewRowsPill: View {
    let count: Int
    let action: () -> Void

    var body: some View {
        Button {
            Haptics.tick()
            action()
        } label: {
            Text("↑ \(count) new").font(.bugeye(.labelSmall)).monospacedDigit()
                .foregroundColor(BugeyeTheme.onAccent)
                .padding(.horizontal, Space.s16).padding(.vertical, Space.s8)
                .background(BugeyeTheme.accent, in: Capsule())
                .bugeyeShadow(.e1)
        }
        .buttonStyle(PressableStyle())
        .padding(.top, Space.s8)
        .accessibilityLabel("\(count) new, scroll to top")
        .accessibilityIdentifier("bugeye.live.newPill")
    }
}
