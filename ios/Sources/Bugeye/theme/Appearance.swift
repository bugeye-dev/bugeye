import SwiftUI
import UIKit

/// Whether Bugeye draws light or dark. The sun/moon button on Bugeye's home overrides it until reset.
public enum BugeyeAppearance: String, Sendable, CaseIterable {
    /// Follows the app: its window's style override, then `UIUserInterfaceStyle` in Info.plist, then the system.
    /// Set it only if the app supports dark mode.
    case auto
    /// Always light. The default.
    case light
    /// Always dark. Set this for a dark-only app.
    case dark
}

/// Light or dark: the toggle's saved choice, then the config, then the host app.
enum Appearance {
    static func style(
        chosen: BugeyeAppearance, configured: BugeyeAppearance, host: UIUserInterfaceStyle
    ) -> UIUserInterfaceStyle {
        switch chosen == .auto ? configured : chosen {
        case .light: return .light
        case .dark: return .dark
        case .auto: return host
        }
    }

    /// The style the host pinned, or `.unspecified` when it follows the system.
    static func hostStyle(
        window: UIWindow?, infoPlist: [String: Any]? = Bundle.main.infoDictionary
    ) -> UIUserInterfaceStyle {
        if let window, window.overrideUserInterfaceStyle != .unspecified { return window.overrideUserInterfaceStyle }
        if let root = window?.rootViewController, root.overrideUserInterfaceStyle != .unspecified {
            return root.overrideUserInterfaceStyle
        }
        switch infoPlist?["UIUserInterfaceStyle"] as? String {
        case "Light": return .light
        case "Dark": return .dark
        default: return .unspecified
        }
    }
}

/// The toggle's choice, in Bugeye's own defaults suite. Auto is stored as nothing, so the config decides.
final class AppearanceStore: ObservableObject {
    static let shared = AppearanceStore(defaults: BugeyeStorage.preferences)
    static let key = "bugeye.appearance"

    private let defaults: UserDefaults
    @Published private(set) var chosen: BugeyeAppearance

    init(defaults: UserDefaults) {
        self.defaults = defaults
        chosen = defaults.string(forKey: Self.key).flatMap(BugeyeAppearance.init(rawValue:)) ?? .auto
    }

    func choose(_ value: BugeyeAppearance) {
        chosen = value
        if value == .auto {
            defaults.removeObject(forKey: Self.key)
        } else {
            defaults.set(value.rawValue, forKey: Self.key)
        }
    }

    /// The style for Bugeye's windows over the app's `window`.
    func style(over window: UIWindow?) -> UIUserInterfaceStyle {
        Appearance.style(
            chosen: chosen, configured: BugeyeHub.config.appearance, host: Appearance.hostStyle(window: window))
    }
}

/// Sun/moon: a tap switches light and dark, a long press offers Auto, Light and Dark.
struct AppearanceButton: View {
    static let identifier = "bugeye.appearance"

    @ObservedObject private var store = AppearanceStore.shared
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let dark = scheme == .dark
        Menu {
            Picker("Appearance", selection: Binding(get: { store.chosen }, set: choose)) {
                ForEach(BugeyeAppearance.allCases, id: \.self) { option in
                    Text(option.rawValue.capitalized).tag(option)
                }
            }
        } label: {
            IconFace(symbol: dark ? "sun.max" : "moon")
        } primaryAction: {
            choose(dark ? .light : .dark)
        }
        .menuStyle(.button)
        .buttonStyle(PressableStyle())
        .accessibilityLabel(dark ? "Switch to light appearance" : "Switch to dark appearance")
        .accessibilityIdentifier(Self.identifier)
    }

    private func choose(_ value: BugeyeAppearance) {
        store.choose(value)
        OverlayPresenter.shared.applyAppearance()
    }
}
