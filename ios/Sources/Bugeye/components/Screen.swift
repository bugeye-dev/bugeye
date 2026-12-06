import SwiftUI
import UIKit

private struct BackActionKey: EnvironmentKey {
    static let defaultValue: (() -> Void)? = nil
}

extension EnvironmentValues {
    /// Set by a cover, which has no navigation stack to pop.
    var bugeyeBack: (() -> Void)? {
        get { self[BackActionKey.self] }
        set { self[BackActionKey.self] = newValue }
    }
}

/// An icon in a 44 pt target, 24 pt on the top bar.
struct BarButton: View {
    let symbol: String
    let label: String
    var identifier: String?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: 18, weight: .semibold))
                .foregroundColor(BugeyeTheme.textPrimary)
                .frame(width: Space.touch, height: Space.touch).contentShape(Rectangle())
        }
        .buttonStyle(PressableStyle())
        .accessibilityLabel(label)
        .accessibilityIdentifier(identifier ?? "")
    }
}

struct TopBar<Trailing: View>: View {
    let title: String
    var subtitle: String?
    var onBack: (() -> Void)?
    @ViewBuilder var trailing: () -> Trailing

    var body: some View {
        HStack(spacing: Space.s4) {
            if let onBack {
                BarButton(symbol: "chevron.left", label: "Back", identifier: "bugeye.back", action: onBack)
            }
            VStack(alignment: .leading, spacing: 0) {
                Text(title).font(.bugeye(.topBarTitle)).foregroundColor(BugeyeTheme.textPrimary)
                    .lineLimit(1).minimumScaleFactor(0.8).accessibilityAddTraits(.isHeader)
                if let subtitle {
                    Text(subtitle).font(.bugeye(.topBarSubtitle)).foregroundColor(BugeyeTheme.textSecondary).lineLimit(
                        1)
                }
            }
            .padding(.leading, onBack == nil ? Space.s10 : 0)
            Spacer(minLength: Space.s8)
            HStack(spacing: Space.s8) { trailing() }
        }
        .padding(.leading, Space.s6).padding(.trailing, Space.s6 + Space.s4)
        .padding(.top, Space.s4).padding(.bottom, Space.s6)
        .frame(minHeight: 62)
    }
}

private struct ScreenFrame<Trailing: View>: ViewModifier {
    let title: String
    let subtitle: String?
    let back: Bool
    @ViewBuilder let trailing: () -> Trailing
    @Environment(\.dismiss) private var dismiss
    @Environment(\.bugeyeBack) private var coverBack

    func body(content: Content) -> some View {
        VStack(spacing: 0) {
            TopBar(
                title: title, subtitle: subtitle, onBack: back ? { (coverBack ?? { dismiss() })() } : nil,
                trailing: trailing)
            content.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        }
        .bugeyeChrome()
    }
}

/// Hiding the system bar drops the edge swipe; this puts it back for Bugeye's own stacks only.
private struct PopGesture: UIViewControllerRepresentable {
    final class Controller: UIViewController, UIGestureRecognizerDelegate {
        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            navigationController?.interactivePopGestureRecognizer?.delegate = self
        }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            (navigationController?.viewControllers.count ?? 0) > 1
        }
    }

    func makeUIViewController(context: Context) -> Controller { Controller() }
    func updateUIViewController(_ controller: Controller, context: Context) {}
}

extension View {
    /// Canvas behind, no system bar, edge swipe back.
    func bugeyeChrome() -> some View {
        background(BugeyeTheme.canvas.ignoresSafeArea()).navigationBarHidden(true).background(PopGesture())
    }

    /// The design system's screen: a top bar over the canvas. `back: false` for roots and sheets.
    func bugeyeScreen<Trailing: View>(
        title: String, subtitle: String? = nil, back: Bool = true, @ViewBuilder trailing: @escaping () -> Trailing
    ) -> some View {
        modifier(ScreenFrame(title: title, subtitle: subtitle, back: back, trailing: trailing))
    }

    func bugeyeScreen(title: String, subtitle: String? = nil, back: Bool = true) -> some View {
        bugeyeScreen(title: title, subtitle: subtitle, back: back, trailing: { EmptyView() })
    }
}

/// A cover, not a push: a rebuilt row tears down a NavigationLink and pops the screen mid-inspection.
struct CoverNavigation<Content: View>: View {
    let onBack: () -> Void
    @ViewBuilder let content: () -> Content

    var body: some View {
        NavigationStack { content() }.environment(\.bugeyeBack, onBack)
    }
}

/// The scrolling body of a screen: 16 at the sides, 24 at the bottom, children 16 apart.
struct ScreenScroll<Content: View>: View {
    var spacing: CGFloat = Space.s16
    @ViewBuilder let content: () -> Content

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: spacing) { content() }
                .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
        }
        .dismissesKeyboardOnScroll()
    }
}
