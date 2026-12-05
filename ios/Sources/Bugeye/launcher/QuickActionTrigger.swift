import UIKit

enum QuickActionTrigger {
    /// Registers the Home Screen quick action (long-press the app icon) at runtime, so there is
    /// nothing to add to Info.plist.
    static func register() {
        let config = BugeyeConfig.shared
        let item = UIApplicationShortcutItem(
            type: config.quickActionType,
            localizedTitle: "Bugeye",
            localizedSubtitle: config.badgeText,
            icon: UIApplicationShortcutIcon(systemImageName: "ladybug"),
            userInfo: nil
        )
        DispatchQueue.main.async {
            var items = UIApplication.shared.shortcutItems ?? []
            items.removeAll { $0.type == config.quickActionType }
            UIApplication.shared.shortcutItems = [item] + items
        }
    }

    /// Returns true when the shortcut was ours and the tools were opened.
    @discardableResult
    static func handle(_ item: UIApplicationShortcutItem) -> Bool {
        guard item.type == BugeyeConfig.shared.quickActionType else { return false }
        OverlayPresenter.shared.openOnFirstActiveScene(delay: 1)
        return true
    }
}
