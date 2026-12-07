import UIKit

enum QuickActionTrigger {
    /// iOS shows at most four Home Screen quick actions.
    static let maxItems = 4

    /// Registered at runtime so Info.plist needs nothing. Skipped when the app uses all four slots.
    static func register() {
        let config = BugeyeHub.config
        let item = UIApplicationShortcutItem(
            type: config.quickActionType,
            localizedTitle: "Open Bugeye",
            localizedSubtitle: config.badgeText,
            icon: UIApplicationShortcutIcon(systemImageName: "ladybug"),
            userInfo: nil
        )
        update { merged($0, adding: item) }
    }

    /// Dynamic shortcuts persist across launches, so turning it off, or a build that refuses to start, must clear it.
    static func unregister() {
        let types: Set<String> = [BugeyeHub.config.quickActionType, "dev.bugeye.open"]
        update { removed($0, types: types) }
    }

    private static func update(_ change: @escaping ([UIApplicationShortcutItem]) -> [UIApplicationShortcutItem]) {
        DispatchQueue.main.async {
            let current = UIApplication.shared.shortcutItems ?? []
            let next = change(current)
            let signature: ([UIApplicationShortcutItem]) -> [String] = {
                $0.map { "\($0.type)|\($0.localizedTitle)|\($0.localizedSubtitle ?? "")" }
            }
            if signature(next) != signature(current) { UIApplication.shared.shortcutItems = next }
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

    /// Removes only Bugeye's items and keeps the app's own in their order.
    static func removed(_ existing: [UIApplicationShortcutItem], types: Set<String>) -> [UIApplicationShortcutItem] {
        existing.filter { !types.contains($0.type) }
    }

    @discardableResult
    static func handle(_ item: UIApplicationShortcutItem) -> Bool {
        guard BugeyeHub.isInstalled, item.type == BugeyeHub.config.quickActionType else { return false }
        OverlayPresenter.shared.openOnFirstActiveScene(delay: 1)
        return true
    }
}
