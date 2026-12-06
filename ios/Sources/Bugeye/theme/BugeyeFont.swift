import CoreText
import SwiftUI
import UIKit

enum BugeyeFont {
    /// Registers the bundled Onest once for this process; false means the system font is used.
    static let isAvailable: Bool = {
        guard let url = Bundle.module.url(forResource: "Onest", withExtension: "ttf", subdirectory: "Fonts") else {
            return false
        }
        var error: Unmanaged<CFError>?
        if !CTFontManagerRegisterFontsForURL(url as CFURL, .process, &error) {
            let code = error.map { CFErrorGetCode($0.takeRetainedValue()) }
            if code != CTFontManagerError.alreadyRegistered.rawValue { return false }
        }
        return UIFont(name: postScriptName(.regular), size: 12) != nil
    }()

    static func postScriptName(_ weight: Font.Weight) -> String {
        switch weight {
        case .bold, .heavy, .black: return "Onest-Bold"
        case .semibold: return "Onest-SemiBold"
        case .medium: return "Onest-Medium"
        case .light, .ultraLight, .thin: return "Onest-Light"
        default: return "Onest-Regular"
        }
    }

    static func baseSize(_ style: Font.TextStyle) -> CGFloat {
        switch style {
        case .largeTitle: return 34
        case .title: return 28
        case .title2: return 22
        case .title3: return 20
        case .callout: return 16
        case .subheadline: return 15
        case .footnote: return 13
        case .caption: return 12
        case .caption2: return 11
        default: return 17
        }
    }
}

extension Font {
    /// Onest at a text style's size. It scales with Dynamic Type, and falls back to the system font.
    static func bugeye(_ style: Font.TextStyle, _ weight: Font.Weight? = nil) -> Font {
        let weight = weight ?? (style == .headline ? .semibold : .regular)
        guard BugeyeFont.isAvailable else { return .system(style).weight(weight) }
        return .custom(BugeyeFont.postScriptName(weight), size: BugeyeFont.baseSize(style), relativeTo: style)
    }
}
