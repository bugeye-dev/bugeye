import UIKit

extension Notification.Name {
    static let bugeyeShakeDetected = Notification.Name("bugeye.shakeDetected")
}

enum ShakeTrigger {
    private static var observer: NSObjectProtocol?

    /// True from `start()`, so apps that never install Bugeye aren't affected by the `UIWindow` override.
    static var isActive = false

    static func start() {
        isActive = true
        guard observer == nil else { return }
        observer = NotificationCenter.default.addObserver(forName: .bugeyeShakeDetected,
                                                          object: nil,
                                                          queue: .main) { _ in
            OverlayPresenter.shared.toggle()
        }
    }

    @discardableResult
    static func notifyIfShake(_ motion: UIEvent.EventSubtype,
                              isActive: Bool = ShakeTrigger.isActive,
                              openOnShake: Bool = BugeyeHub.config.openOnShake) -> Bool {
        guard motion == .motionShake, isActive, openOnShake else { return false }
        NotificationCenter.default.post(name: .bugeyeShakeDetected, object: nil)
        return true
    }
}

extension UIWindow {
    // UIWindow is the last responder, so this catches shakes whichever view is focused.
    open override func motionEnded(_ motion: UIEvent.EventSubtype, with event: UIEvent?) {
        ShakeTrigger.notifyIfShake(motion)
        super.motionEnded(motion, with: event)
    }
}
