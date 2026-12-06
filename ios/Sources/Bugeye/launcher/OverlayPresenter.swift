import SwiftUI
import UIKit

final class OverlayPresenter {
    static let shared = OverlayPresenter()

    private var window: UIWindow?
    private weak var previousKeyWindow: UIWindow?
    private(set) var appScreenshot: UIImage?
    private var sweptExports = false

    private let resolver: PresentationHostResolver
    private let center: NotificationCenter

    private convenience init() {
        self.init(resolver: .live, center: .default)
    }

    init(resolver: PresentationHostResolver, center: NotificationCenter) {
        self.resolver = resolver
        self.center = center
    }

    /// Waits for the app to be active, then a short delay so startup traffic is captured.
    func openOnFirstActiveScene(delay: TimeInterval = 3) {
        onFirstActiveScene { [weak self] _ in
            DispatchQueue.main.asyncAfter(deadline: .now() + delay) { self?.show() }
        }
    }

    /// The bubble needs a window to attach to, which does not exist yet at install() time.
    func showFloatingButtonOnFirstActiveScene() {
        onFirstActiveScene { host in
            FloatingBubble.shared.show(in: host)
        }
    }

    /// Runs `work` once: on the first active scene, or the app's window in apps without scenes.
    func onFirstActiveScene(_ work: @escaping (PresentationHost) -> Void) {
        if let host = resolver.resolve() {
            work(host)
            return
        }
        var tokens: [NSObjectProtocol] = []
        var done = false
        let attempt: (Notification) -> Void = { [weak self] _ in
            guard !done, let host = self?.resolver.resolve() else { return }
            done = true
            tokens.forEach { self?.center.removeObserver($0) }
            tokens.removeAll()
            work(host)
        }
        tokens.append(
            center.addObserver(
                forName: UIScene.didActivateNotification,
                object: nil, queue: .main, using: attempt))
        tokens.append(
            center.addObserver(
                forName: UIApplication.didBecomeActiveNotification,
                object: nil, queue: .main, using: attempt))
    }

    func toggle() {
        onMain {
            if self.window == nil {
                self.presentWindow()
            } else {
                self.dismissWindow()
            }
        }
    }

    func show() {
        onMain { self.presentWindow() }
    }

    func hide() {
        onMain { self.dismissWindow() }
    }

    /// Callers pass masked text unless the user asked otherwise.
    func share(text: String) {
        onMain {
            guard let root = self.window?.rootViewController else { return }
            var top = root
            while let presented = top.presentedViewController { top = presented }
            let activity = UIActivityViewController(activityItems: [text], applicationActivities: nil)
            activity.popoverPresentationController?.sourceView = top.view
            top.present(activity, animated: true)
        }
    }

    /// The export's folder is deleted when the sheet finishes, since the file may hold secrets.
    func share(fileURL: URL) {
        onMain {
            guard let root = self.window?.rootViewController else {
                ExportFiles.discard(fileURL)
                return
            }
            var top = root
            while let presented = top.presentedViewController { top = presented }
            let activity = UIActivityViewController(activityItems: [fileURL], applicationActivities: nil)
            activity.completionWithItemsHandler = { _, _, _, _ in ExportFiles.discard(fileURL) }
            activity.popoverPresentationController?.sourceView = top.view
            top.present(activity, animated: true)
        }
    }

    /// Forgets the app picture once exported or the tools close: it is unmasked.
    func discardScreenshot() {
        onMain { self.appScreenshot = nil }
    }

    private func presentWindow() {
        guard window == nil else { return }
        guard let host = resolver.resolve() else { return }
        sweepOldExportsOnce()
        // Before the tools cover the app: this is the picture "Share session" attaches.
        appScreenshot = AppSnapshot.capture(in: host)
        BugeyeTheme.refreshAccent(keyWindow: host.keyWindow)
        // The bubble would float on top of the tools it just opened.
        FloatingBubble.shared.setHiddenWhileToolsVisible(true)
        previousKeyWindow = host.keyWindow
        let overlay = host.makeWindow(ToolsWindow.self)
        overlay.windowLevel = .statusBar + 1
        overlay.backgroundColor = .clear
        overlay.rootViewController = UIHostingController(
            rootView: RootView(onClose: { [weak self] in
                self?.hide()
            }))
        overlay.makeKeyAndVisible()
        window = overlay
    }

    /// Exports an earlier run left behind (killed mid-share) go the first time the tools open.
    private func sweepOldExportsOnce() {
        guard !sweptExports else { return }
        sweptExports = true
        DispatchQueue.global(qos: .utility).async { ExportFiles.sweep() }
    }

    private func dismissWindow() {
        window?.isHidden = true
        window = nil
        appScreenshot = nil
        previousKeyWindow?.makeKey()
        FloatingBubble.shared.setHiddenWhileToolsVisible(false)
    }

    private func onMain(_ work: @escaping () -> Void) {
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }
}
