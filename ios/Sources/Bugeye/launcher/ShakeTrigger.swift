import UIKit

extension Notification.Name {
    static let bugeyeShakeDetected = Notification.Name("bugeye.shakeDetected")
}

enum ShakeTrigger {
    private static var observer: NSObjectProtocol?

    /// Toggles the tools whenever a shake is detected.
    static func start() {
        guard observer == nil else { return }
        observer = NotificationCenter.default.addObserver(forName: .bugeyeShakeDetected,
                                                          object: nil,
                                                          queue: .main) { _ in
            OverlayPresenter.shared.toggle()
        }
    }
}

extension UIWindow {
    // UIWindow is the last responder, so overriding here catches shakes no matter which view is focused.
    open override func motionEnded(_ motion: UIEvent.EventSubtype, with event: UIEvent?) {
        if motion == .motionShake {
            NotificationCenter.default.post(name: .bugeyeShakeDetected, object: nil)
        }
        super.motionEnded(motion, with: event)
    }
}
