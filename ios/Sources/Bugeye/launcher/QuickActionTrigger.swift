import UIKit

enum QuickActionTrigger {
    /// iOS shows at most four Home Screen quick actions.
    static let maxItems = 4

    /// Registered at runtime so Info.plist needs nothing. Skipped when the app uses all four slots.
    static func register() {
        let config = BugeyeHub.config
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
            let signature: ([UIApplicationShortcutItem]) -> [String] = {
                $0.map { "\($0.type)|\($0.localizedSubtitle ?? "")" }
            }
            if signature(merged) != signature(current) { UIApplication.shared.shortcutItems = merged }
        }
    }

    /// Dynamic shortcuts persist across launches, so a build that no longer starts Bugeye must clear it.
    static func unregister() {
        let types: Set<String> = [BugeyeHub.config.quickActionType, "dev.bugeye.open"]
        DispatchQueue.main.async {
            let current = UIApplication.shared.shortcutItems ?? []
            let kept = current.filter { !types.contains($0.type) }
            if kept.count != current.count { UIApplication.shared.shortcutItems = kept }
        }
    }

    /// Appends only under `maxItems`, refreshes a same-type entry in place, keeps the app's own order.
    static func merged(
        _ existing: [UIApplicationShortcutItem],
        adding item: UIApplicationShortcutItem
    ) -> [UIApplicationShortcutItem] {
        if let index = existing.firstIndex(where: { $0.type == item.type }) {
            var result = existing
            result[index] = item
            return result.enumerated().filter { $0.offset == index || $0.element.type != item.type }.map(\.element)
        }
        guard existing.count < maxItems else { return existing }
        return existing + [item]
    }

    @discardableResult
    static func handle(_ item: UIApplicationShortcutItem) -> Bool {
        guard BugeyeHub.isInstalled, item.type == BugeyeHub.config.quickActionType else { return false }
        OverlayPresenter.shared.openOnFirstActiveScene(delay: 1)
        return true
    }
}
