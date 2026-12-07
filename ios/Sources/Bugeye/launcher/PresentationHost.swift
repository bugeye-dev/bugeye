import UIKit

/// A window scene, or in apps without a `UIScene` manifest, the app's own window.
enum PresentationHost {
    case scene(UIWindowScene)
    case window(UIWindow)

    var scene: UIWindowScene? {
        if case .scene(let scene) = self { return scene }
        return nil
    }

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

    /// The app's own window: Bugeye's sit above the normal level.
    var appWindow: UIWindow? {
        switch self {
        case .scene(let scene):
            let own = scene.windows.filter { $0.windowLevel == .normal }
            return own.first { $0.isKeyWindow } ?? own.first
        case .window(let window): return window
        }
    }

    /// A window for Bugeye, already wearing its light or dark style.
    func makeWindow<W: UIWindow>(_ type: W.Type) -> W {
        let made: W
        switch self {
        case .scene(let scene): made = W(windowScene: scene)
        case .window(let window): made = W(frame: window.bounds)
        }
        made.overrideUserInterfaceStyle = AppearanceStore.shared.style(over: appWindow)
        return made
    }
}

struct PresentationHostResolver {
    var scenes: () -> [UIWindowScene]
    var appWindow: () -> UIWindow?

    static let live = PresentationHostResolver(
        scenes: { UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene } },
        appWindow: { PresentationHostResolver.liveAppWindow() }
    )

    /// Prefers the active scene, then one with a key window, then the first, then the app window.
    func resolve() -> PresentationHost? {
        let all = scenes()
        if let scene = all.first(where: { $0.activationState == .foregroundActive })
            ?? all.first(where: { $0.windows.contains(where: \.isKeyWindow) })
            ?? all.first
        {
            return .scene(scene)
        }
        return appWindow().map { .window($0) }
    }

    /// Only reached by apps without scenes, where `UIApplication.windows` is the only way in.
    private static func liveAppWindow() -> UIWindow? {
        let application = UIApplication.shared
        if let window = application.delegate?.window, let window { return window }
        let windows = application.windows
        return windows.first { $0.isKeyWindow } ?? windows.first
    }
}
