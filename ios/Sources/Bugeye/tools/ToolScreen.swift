import SwiftUI

extension Bugeye {
    /// Experimental, and may change in a minor release. Shows the app's own SwiftUI screen under Bugeye's
    /// top bar, without Bugeye's theme. Register it inside `#if DEBUG`; `content` runs on the main thread.
    public static func registerScreen<Content: View>(
        _ id: String,
        title: String,
        section: String = "App",
        @ViewBuilder content: @escaping @MainActor (BugeyeScreenScope) -> Content
    ) {
        addTool(id, title: title, section: section, kind: .screen { AnyView(content($0)) })
    }
}

/// What an app screen can ask of Bugeye. Experimental.
public struct BugeyeScreenScope: Sendable {
    let onClose: @Sendable () -> Void
    let onMessage: @Sendable (String) -> Void

    /// Goes back to where the screen was opened from. Callable from any thread.
    public func close() { onClose() }

    /// Shows `text` briefly. Callable from any thread.
    public func showMessage(_ text: String) { onMessage(text) }
}

extension ToolSection {
    /// The screen a section of exactly one screen opens straight from Home.
    var soleScreen: ToolItem? {
        guard items.count == 1, case .screen = items[0].kind else { return nil }
        return items[0]
    }
}

/// Main-thread state behind a screen's scope.
private final class ScreenHost: ObservableObject {
    @Published var message: String?
    @Published private(set) var closeRequests = 0

    lazy var scope = BugeyeScreenScope(
        onClose: { [weak self] in DispatchQueue.main.async { self?.closeRequests += 1 } },
        onMessage: { [weak self] text in DispatchQueue.main.async { self?.message = text } })
}

/// An app screen in Bugeye's frame. The content keeps the app's own tint and a plain background.
struct ToolScreenView: View {
    let id: String
    @ObservedObject private var registry = ToolRegistry.shared
    @StateObject private var host = ScreenHost()
    @Environment(\.dismiss) private var dismiss
    @Environment(\.bugeyeBack) private var coverBack

    var body: some View {
        Group {
            if let item = registry.items.first(where: { $0.id == id }), case .screen(let content) = item.kind {
                content(host.scope)
                    .tint(nil)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                    .background(Color(.systemBackground).ignoresSafeArea(edges: .bottom))
                    .bugeyeScreen(title: item.title, subtitle: item.section)
            } else {
                EmptyState(
                    systemImage: "rectangle.dashed", title: "Screen not available",
                    message: "The app removed this screen."
                )
                .bugeyeScreen(title: "Screen")
            }
        }
        .bugeyeToast($host.message)
        .onChange(of: host.closeRequests) { _ in (coverBack ?? { dismiss() })() }
    }
}
