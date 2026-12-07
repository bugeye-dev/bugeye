import CoreText
import SwiftUI
import UIKit

enum BugeyeFont {
    /// Registers the bundled Onest once for this process; false means the system font is used.
    static let isAvailable: Bool = register("Onest", postScriptName: postScriptName(.regular))

    /// Registers the bundled JetBrains Mono for JSON; false means the system monospaced font is used.
    static let isCodeAvailable: Bool = register("JetBrainsMono-Regular", postScriptName: codePostScriptName)

    static let codePostScriptName = "JetBrainsMono-Regular"

    private static func register(_ file: String, postScriptName: String) -> Bool {
        guard let url = Bundle.module.url(forResource: file, withExtension: "ttf", subdirectory: "Fonts") else {
            return false
        }
        var error: Unmanaged<CFError>?
        if !CTFontManagerRegisterFontsForURL(url as CFURL, .process, &error) {
            let code = error.map { CFErrorGetCode($0.takeRetainedValue()) }
            if code != CTFontManagerError.alreadyRegistered.rawValue { return false }
        }
        return UIFont(name: postScriptName, size: 12) != nil
    }

    static func postScriptName(_ weight: Font.Weight) -> String {
        switch weight {
        case .bold, .heavy, .black: return "Onest-Bold"
        case .semibold: return "Onest-SemiBold"
        case .medium: return "Onest-Medium"
        case .light, .ultraLight, .thin: return "Onest-Light"
        default: return "Onest-Regular"
        }
    }
}

/// The type roles of the design system: size, weight, the Dynamic Type style it scales with.
enum TypeRole: CaseIterable {
    case pageTitle, topBarTitle, sectionTitle, titleLarge, body, bodyStrong, button, search
    case supporting, topBarSubtitle, supportingStrong, labelSmall, link, mono, overline, tab, badge, caption

    var size: CGFloat {
        switch self {
        case .pageTitle: return 24
        case .topBarTitle, .sectionTitle: return 20
        case .titleLarge: return 16
        case .body, .bodyStrong, .button: return 14
        case .search: return 13
        case .supporting, .topBarSubtitle, .supportingStrong, .labelSmall, .link, .mono: return 12
        case .overline, .tab: return 11
        case .badge: return 10
        case .caption: return 9
        }
    }

    var weight: Font.Weight {
        switch self {
        case .pageTitle, .topBarTitle, .sectionTitle, .titleLarge, .button, .labelSmall, .link, .overline: return .bold
        case .bodyStrong, .supportingStrong, .badge, .caption: return .semibold
        case .tab: return .medium
        default: return .regular
        }
    }

    var style: Font.TextStyle {
        switch self {
        case .pageTitle: return .title
        case .topBarTitle, .sectionTitle: return .title3
        case .titleLarge: return .headline
        case .body, .bodyStrong, .button, .search: return .subheadline
        case .supporting, .topBarSubtitle, .supportingStrong, .labelSmall, .link, .mono: return .footnote
        case .overline, .tab, .badge, .caption: return .caption2
        }
    }

    var tracking: CGFloat {
        switch self {
        case .body, .search: return -0.25
        case .overline: return 2
        case .badge: return 0.6
        default: return 0
        }
    }

    var uppercased: Bool { self == .overline || self == .badge }
}

extension Font {
    /// Onest at a design-system role. It scales with Dynamic Type, and falls back to the system font.
    static func bugeye(_ role: TypeRole, _ weight: Font.Weight? = nil) -> Font {
        let weight = weight ?? role.weight
        if role == .mono { return .system(size: role.size, weight: weight, design: .monospaced).leading(.standard) }
        guard BugeyeFont.isAvailable else { return .system(role.style).weight(weight) }
        return .custom(BugeyeFont.postScriptName(weight), size: role.size, relativeTo: role.style)
    }
}

extension View {
    /// The role's font and tracking. Numbers use tabular figures.
    func bugeyeType(_ role: TypeRole, _ weight: Font.Weight? = nil) -> some View {
        font(.bugeye(role, weight)).tracking(role.tracking)
    }
}
