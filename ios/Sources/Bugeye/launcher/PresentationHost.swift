import UIKit

/// Where overlay windows attach: a window scene, or — in apps without a `UIScene` manifest —
/// the app's own window.
enum PresentationHost {
    case scene(UIWindowScene)
    case window(UIWindow)

    var scene: UIWindowScene? {
        if case .scene(let scene) = self { return scene }
        return nil
    }

    /// Bounds of the screen area the overlay can use.
    var bounds: CGRect {
        switch self {
        case .scene(let scene): return scene.coordinateSpace.bounds
        case .window(let window): return window.bounds
        }
    }

    var keyWindow: UIWindow? {
        switch self {
        case .scene(let scene): return scene.windows.first { $0.isKeyWindow }
        case .window(let window): return window.isKeyWindow ? window : nil
        }
    }

    /// Creates an overlay window of type `W` attached to this host.
    func makeWindow<W: UIWindow>(_ type: W.Type) -> W {
        switch self {
        case .scene(let scene): return W(windowScene: scene)
        case .window(let window): return W(frame: window.bounds)
        }
    }
}

/// Finds the host to attach to. The inputs are injectable so the choice can be tested.
struct PresentationHostResolver {
    var scenes: () -> [UIWindowScene]
    /// The app's main window, for apps that never get a scene.
    var appWindow: () -> UIWindow?

    static let live = PresentationHostResolver(
        scenes: { UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene } },
        appWindow: { PresentationHostResolver.liveAppWindow() }
    )

    /// The foreground-active scene, else a scene that has a key window (not a background or
    /// external-display scene), else the first scene, else (only when the app has no scenes at all)
    /// the app's window.
    func resolve() -> PresentationHost? {
        let all = scenes()
        if let scene = all.first(where: { $0.activationState == .foregroundActive })
            ?? all.first(where: { $0.windows.contains(where: \.isKeyWindow) })
            ?? all.first {
            return .scene(scene)
        }
        return appWindow().map { .window($0) }
    }

    /// Only reached by apps without scenes, where `UIApplication.windows` is the only way to find
    /// a window the app did not hand to its delegate.
    private static func liveAppWindow() -> UIWindow? {
        let application = UIApplication.shared
        if let window = application.delegate?.window, let window { return window }
        let windows = application.windows
        return windows.first { $0.isKeyWindow } ?? windows.first
    }
}
