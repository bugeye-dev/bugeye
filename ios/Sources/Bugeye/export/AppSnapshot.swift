import UIKit

enum AppSnapshot {
    /// The key window, else the topmost visible one, without Bugeye's own windows.
    static func capture(in host: PresentationHost) -> UIImage? {
        let windows: [UIWindow]
        switch host {
        case .scene(let scene): windows = scene.windows
        case .window(let window): windows = [window]
        }
        let candidates = windows.filter { window in
            !window.isHidden && !(window is BubbleWindow) && !(window is ToolsWindow)
        }
        let target = candidates.first(where: \.isKeyWindow) ?? candidates.max { $0.windowLevel < $1.windowLevel }
        guard let target, target.bounds.width > 0, target.bounds.height > 0 else { return nil }
        let renderer = UIGraphicsImageRenderer(bounds: target.bounds)
        return renderer.image { _ in
            target.drawHierarchy(in: target.bounds, afterScreenUpdates: false)
        }
    }
}

final class ToolsWindow: UIWindow {}
