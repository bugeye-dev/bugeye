import SwiftUI
import UIKit

final class OverlayPresenter {
    static let shared = OverlayPresenter()

    private var window: UIWindow?
    private weak var previousKeyWindow: UIWindow?
    private(set) var appScreenshot: UIImage?
    private var sweptExports = false
    /// Where the bubble was when it opened the tools, so they can close back into it.
    private var openOrigin: CGPoint?
    private var motion: UIViewPropertyAnimator?
    private var closing = false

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
                self.presentWindow(from: nil)
            } else {
                self.dismissWindow()
            }
        }
    }

    func show() {
        onMain { self.presentWindow(from: nil) }
    }

    /// Opens the tools growing out of `origin`, the bubble's centre in the host's coordinates.
    func show(from origin: CGPoint, opening target: BugeyeFailure.Source? = nil) {
        onMain { self.presentWindow(from: origin, opening: target) }
    }

    func hide() {
        onMain { self.dismissWindow() }
    }

    /// Restyles Bugeye's windows after the toggle; the open tools cross-fade unless Reduce Motion is on.
    func applyAppearance() {
        onMain {
            guard let host = self.resolver.resolve() else { return }
            let style = AppearanceStore.shared.style(over: host.appWindow)
            host.scene?.windows.filter { $0 is BubbleWindow }.forEach { $0.overrideUserInterfaceStyle = style }
            guard let tools = self.window, tools.overrideUserInterfaceStyle != style else { return }
            if UIAccessibility.isReduceMotionEnabled {
                tools.overrideUserInterfaceStyle = style
            } else {
                UIView.transition(
                    with: tools, duration: Motion.themeFade, options: [.transitionCrossDissolve, .allowUserInteraction]
                ) { tools.overrideUserInterfaceStyle = style }
            }
        }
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

    private func presentWindow(from origin: CGPoint?, opening target: BugeyeFailure.Source? = nil) {
        if window != nil, closing {
            reopen()
            return
        }
        guard window == nil else { return }
        guard let host = resolver.resolve() else { return }
        ToolsOnScreen.shared.set(true)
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
        let root = UIHostingController(
            rootView: RootView(opening: target) { [weak self] in
                self?.hide()
            })
        root.view.backgroundColor = .clear
        overlay.rootViewController = root
        openOrigin = origin
        let reduce = UIAccessibility.isReduceMotionEnabled
        root.view.alpha = 0
        overlay.makeKeyAndVisible()
        // Lay out before scaling: a frame set under the scale would leave the panel oversized and off-screen.
        overlay.layoutIfNeeded()
        root.view.transform = PanelMotion.hidden(origin: origin, in: host.bounds.size, reduceMotion: reduce)
        window = overlay
        let animator =
            origin != nil && !reduce
            ? UIViewPropertyAnimator(
                duration: PanelMotion.openDuration, timingParameters: UISpringTimingParameters(dampingRatio: 1))
            : UIViewPropertyAnimator(duration: reduce ? 0.15 : PanelMotion.fadeDuration, curve: .easeOut)
        animator.addAnimations {
            root.view.alpha = 1
            root.view.transform = .identity
        }
        motion = animator
        animator.startAnimation()
    }

    /// The tools were asked for again while closing: bring them back from where they are.
    private func reopen() {
        guard let view = window?.rootViewController?.view else { return }
        motion?.stopAnimation(true)
        closing = false
        let animator = UIViewPropertyAnimator(duration: 0.2, curve: .easeOut) {
            view.alpha = 1
            view.transform = .identity
        }
        motion = animator
        animator.startAnimation()
    }

    /// Exports an earlier run left behind (killed mid-share) go the first time the tools open.
    private func sweepOldExportsOnce() {
        guard !sweptExports else { return }
        sweptExports = true
        DispatchQueue.global(qos: .utility).async { ExportFiles.sweep() }
    }

    private func dismissWindow() {
        guard let window, !closing else { return }
        guard let view = window.rootViewController?.view else {
            finishDismissal()
            return
        }
        let reduce = UIAccessibility.isReduceMotionEnabled
        let origin = openOrigin
        let size = view.bounds.size
        closing = true
        motion?.stopAnimation(true)
        let animator = UIViewPropertyAnimator(
            duration: reduce ? 0.15 : PanelMotion.closeDuration, curve: .easeIn)
        animator.addAnimations {
            view.alpha = 0
            view.transform = PanelMotion.hidden(origin: origin, in: size, reduceMotion: reduce)
        }
        animator.addCompletion { [weak self] position in
            guard position == .end else { return }
            self?.finishDismissal()
        }
        motion = animator
        animator.startAnimation()
    }

    private func finishDismissal() {
        window?.isHidden = true
        window = nil
        motion = nil
        closing = false
        openOrigin = nil
        appScreenshot = nil
        previousKeyWindow?.makeKey()
        ToolsOnScreen.shared.set(false)
        FormDrafts.shared.clear()
        FloatingBubble.shared.setHiddenWhileToolsVisible(false, animated: true)
    }

    private func onMain(_ work: @escaping () -> Void) {
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }
}
