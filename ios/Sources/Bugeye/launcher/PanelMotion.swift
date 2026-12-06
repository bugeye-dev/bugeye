import UIKit

/// How the tools window opens out of the bubble and closes back into it.
enum PanelMotion {
    static let openDuration: TimeInterval = 0.35
    static let closeDuration: TimeInterval = 0.22
    static let fadeDuration: TimeInterval = 0.25
    static let bubbleScale: CGFloat = 0.3
    /// How far the panel rises when it fades in with no bubble to grow from.
    static let rise: CGFloat = 12

    /// Scales a view about `origin` (in its own coordinates), so that point stays where it is.
    static func scale(_ scale: CGFloat, about origin: CGPoint, in size: CGSize) -> CGAffineTransform {
        let offset = CGPoint(x: origin.x - size.width / 2, y: origin.y - size.height / 2)
        return CGAffineTransform(translationX: offset.x, y: offset.y)
            .scaledBy(x: scale, y: scale)
            .translatedBy(x: -offset.x, y: -offset.y)
    }

    /// The look of the panel while it is not on screen.
    static func hidden(origin: CGPoint?, in size: CGSize, reduceMotion: Bool) -> CGAffineTransform {
        if reduceMotion { return .identity }
        guard let origin else { return CGAffineTransform(translationX: 0, y: rise) }
        return scale(bubbleScale, about: origin, in: size)
    }
}
