import SwiftUI
import UIKit

final class OverlayPresenter {
    static let shared = OverlayPresenter()

    private var window: UIWindow?
    private weak var previousKeyWindow: UIWindow?
    /// The app as it looked just before the tools were last opened (for "Attach screenshot").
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

    /// Waits for the app to become active, then shows the tools after a short delay so that
    /// startup traffic has been captured and there is something in the list.
    func openOnFirstActiveScene(delay: TimeInterval = 3) {
        onFirstActiveScene { [weak self] _ in
            DispatchQueue.main.asyncAfter(deadline: .now() + delay) { self?.show() }
        }
    }

    /// The floating bubble needs a window to attach to, which does not exist yet at install() time.
    func showFloatingButtonOnFirstActiveScene() {
        onFirstActiveScene { host in
            FloatingBubble.shared.show(in: host)
        }
    }

    /// Runs `work` once, as soon as there is somewhere to attach: the first active scene, or, in an
    /// app without scenes, the app's window once the app becomes active.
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
        tokens.append(center.addObserver(forName: UIScene.didActivateNotification,
                                         object: nil, queue: .main, using: attempt))
        tokens.append(center.addObserver(forName: UIApplication.didBecomeActiveNotification,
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

    /// Presents the system share sheet above the tools window (used for "Share cURL").
    /// Shares `text` as given: callers pass masked text unless the user asked otherwise.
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

    /// Presents the system share sheet for files (a HAR, a session bundle, a rules document).
    /// The export's folder is deleted when the sheet finishes (or at once when it cannot be shown),
    /// because the file may hold secrets.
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

    /// Forgets the picture of the app once it has been exported or the tools close: it is unmasked
    /// and should not stay in memory.
    func discardScreenshot() {
        onMain { self.appScreenshot = nil }
    }

    private func presentWindow() {
        guard window == nil else { return }
        guard let host = resolver.resolve() else { return }
        sweepOldExportsOnce()
        // Before the tools cover the app: this is the picture "Share session" attaches.
        appScreenshot = AppSnapshot.capture(in: host)
        // The bubble would float on top of the tools it just opened.
        FloatingBubble.shared.setHiddenWhileToolsVisible(true)
        previousKeyWindow = host.keyWindow
        let overlay = host.makeWindow(ToolsWindow.self)
        overlay.windowLevel = .statusBar + 1
        overlay.backgroundColor = .clear
        overlay.rootViewController = UIHostingController(rootView: RootView(onClose: { [weak self] in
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
