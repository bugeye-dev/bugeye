import SwiftUI
import UIKit

final class OverlayPresenter {
    static let shared = OverlayPresenter()

    private var window: UIWindow?
    private weak var previousKeyWindow: UIWindow?

    private init() {}

    /// Waits for the first scene to activate, then shows the tools after a short delay so that
    /// startup traffic has been captured and there is something in the list.
    func openOnFirstActiveScene(delay: TimeInterval = 3) {
        onFirstActiveScene { [weak self] _ in
            DispatchQueue.main.asyncAfter(deadline: .now() + delay) { self?.show() }
        }
    }

    /// The floating bubble needs a live window scene, which does not exist yet at install() time.
    func showFloatingButtonOnFirstActiveScene() {
        onFirstActiveScene { scene in
            FloatingBubble.shared.show(in: scene)
        }
    }

    func onFirstActiveScene(_ work: @escaping (UIWindowScene) -> Void) {
        if let scene = Self.activeScene() {
            work(scene)
            return
        }
        var token: NSObjectProtocol?
        token = NotificationCenter.default.addObserver(forName: UIScene.didActivateNotification,
                                                       object: nil,
                                                       queue: .main) { notification in
            guard let scene = notification.object as? UIWindowScene else { return }
            if let token { NotificationCenter.default.removeObserver(token) }
            work(scene)
        }
    }

    private static func activeScene() -> UIWindowScene? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        return scenes.first { $0.activationState == .foregroundActive } ?? scenes.first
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

    private func presentWindow() {
        guard window == nil else { return }
        guard let scene = Self.activeScene() else { return }
        // The bubble would float on top of the tools it just opened.
        FloatingBubble.shared.setHiddenWhileToolsVisible(true)
        previousKeyWindow = scene.windows.first { $0.isKeyWindow }
        let overlay = UIWindow(windowScene: scene)
        overlay.windowLevel = .statusBar + 1
        overlay.backgroundColor = .clear
        overlay.rootViewController = UIHostingController(rootView: RootView(onClose: { [weak self] in
            self?.hide()
        }))
        overlay.makeKeyAndVisible()
        window = overlay
    }

    private func dismissWindow() {
        window?.isHidden = true
        window = nil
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
