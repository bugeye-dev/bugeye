import UIKit

enum QuickActionTrigger {
    /// iOS shows at most four Home Screen quick actions.
    static let maxItems = 4

    /// Registers the Home Screen quick action (long-press the app icon) at runtime, so there is
    /// nothing to add to Info.plist. Appended after the app's own dynamic items, and skipped
    /// when the app already uses all four slots.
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
            let current = UIApplication.shared.shortcutItems ?? []
            let merged = merged(current, adding: item)
            let signature: ([UIApplicationShortcutItem]) -> [String] = { $0.map { "\($0.type)|\($0.localizedSubtitle ?? "")" } }
            if signature(merged) != signature(current) { UIApplication.shared.shortcutItems = merged }
        }
    }

    /// Removes a quick action a previous build registered. Dynamic shortcuts persist across
    /// launches, so a build that no longer starts Bugeye must clear it.
    static func unregister() {
        let types: Set<String> = [BugeyeConfig.shared.quickActionType, "dev.bugeye.open"]
        DispatchQueue.main.async {
            let current = UIApplication.shared.shortcutItems ?? []
            let kept = current.filter { !types.contains($0.type) }
            if kept.count != current.count { UIApplication.shared.shortcutItems = kept }
        }
    }

    /// `existing` with `item` added: appended only when fewer than `maxItems` items exist, never
    /// duplicated (an existing entry of the same type is refreshed in place), and the app's own
    /// items keep their order.
    static func merged(_ existing: [UIApplicationShortcutItem],
                       adding item: UIApplicationShortcutItem) -> [UIApplicationShortcutItem] {
        if let index = existing.firstIndex(where: { $0.type == item.type }) {
            var result = existing
            result[index] = item
            // Drop any further duplicates of our type.
            return result.enumerated().filter { $0.offset == index || $0.element.type != item.type }.map(\.element)
        }
        guard existing.count < maxItems else { return existing }
        return existing + [item]
    }

    /// Returns true when the shortcut was ours and the tools were opened.
    @discardableResult
    static func handle(_ item: UIApplicationShortcutItem) -> Bool {
        guard BugeyeHub.isInstalled, item.type == BugeyeConfig.shared.quickActionType else { return false }
        OverlayPresenter.shared.openOnFirstActiveScene(delay: 1)
        return true
    }
}
