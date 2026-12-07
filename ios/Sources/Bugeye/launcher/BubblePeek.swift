import UIKit

/// The card a long press opens beside the bubble: the last failures, one line each. At the accessibility text
/// sizes it widens as far as `maxWidth` and lets each line wrap.
final class PeekCardView: UIView {
    static let width: CGFloat = 248
    static let rowHeight: CGFloat = 40
    static let inset: CGFloat = 6
    private static let textInset: CGFloat = 12

    private let rows: [UIView]
    private let titles: [String]
    private(set) var highlighted: Int?

    /// With no failures the card holds one line saying so.
    init(failures: [BugeyeFailure], traits: UITraitCollection = .current, maxWidth: CGFloat = .infinity) {
        titles = failures.map(\.title)
        let lines = failures.isEmpty ? ["No failures yet"] : titles
        let metrics = UIFontMetrics(forTextStyle: .subheadline)
        let font = metrics.scaledFont(for: .monospacedSystemFont(ofSize: 14, weight: .medium), compatibleWith: traits)
        let wraps = traits.preferredContentSizeCategory.isAccessibilityCategory
        let width = max(Self.width, min(metrics.scaledValue(for: Self.width, compatibleWith: traits), maxWidth))
        let textWidth = width - (Self.inset + Self.textInset) * 2

        var top = Self.inset
        rows = lines.map { line in
            let label = UILabel()
            label.text = wraps ? Self.breakable(line) : line
            label.font = font
            label.textColor = failures.isEmpty ? UIColor(white: 1, alpha: 0.6) : .white
            label.numberOfLines = wraps ? 0 : 1
            label.lineBreakMode = wraps ? .byWordWrapping : .byTruncatingTail
            let textHeight = ceil(label.sizeThatFits(CGSize(width: textWidth, height: .greatestFiniteMagnitude)).height)
            let row = UIView(
                frame: CGRect(
                    x: Self.inset, y: top, width: width - Self.inset * 2, height: max(Self.rowHeight, textHeight + 20)))
            row.layer.cornerRadius = 11
            label.frame = row.bounds.insetBy(dx: Self.textInset, dy: 0)
            row.addSubview(label)
            top = row.frame.maxY
            return row
        }
        super.init(frame: CGRect(x: 0, y: 0, width: width, height: top + Self.inset))
        backgroundColor = UIColor(red: 0.07, green: 0.07, blue: 0.09, alpha: 0.96)
        layer.cornerRadius = 16
        layer.shadowColor = UIColor.black.cgColor
        layer.shadowOpacity = 0.3
        layer.shadowRadius = 12
        layer.shadowOffset = CGSize(width: 0, height: 4)
        rows.forEach(addSubview)
        isAccessibilityElement = false
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    /// Lets a wrapped line break inside `IllegalStateException` or `com.example` at its word boundaries.
    static func breakable(_ text: String) -> String {
        var result = ""
        var previous: Character?
        for character in text {
            if let previous, (previous.isLowercase && character.isUppercase) || previous == "." || previous == "_" {
                result.append("\u{200B}")
            }
            result.append(character)
            previous = character
        }
        return result
    }

    /// The row under `point` (in the card's own coordinates), or nil off the card or on the empty note.
    func row(at point: CGPoint) -> Int? {
        guard !titles.isEmpty, point.x >= 0, point.x <= bounds.width else { return nil }
        return rows.firstIndex { point.y >= $0.frame.minY && point.y < $0.frame.maxY }
    }

    func highlight(_ index: Int?) {
        guard index != highlighted else { return }
        highlighted = index
        for (position, row) in rows.enumerated() {
            row.backgroundColor = position == index ? UIColor(white: 1, alpha: 0.16) : .clear
        }
    }
}

/// The circle that appears at the bottom while the bubble is dragged: drop on it to hide the bubble.
final class HideTargetView: UIView {
    static let diameter: CGFloat = 56

    private let glyph = UIImageView(
        image: UIImage(
            systemName: "xmark", withConfiguration: UIImage.SymbolConfiguration(pointSize: 18, weight: .bold)))

    override init(frame: CGRect) {
        super.init(frame: CGRect(x: 0, y: 0, width: Self.diameter, height: Self.diameter))
        backgroundColor = UIColor(red: 0.07, green: 0.07, blue: 0.09, alpha: 0.92)
        layer.cornerRadius = Self.diameter / 2
        layer.borderWidth = 1.5
        layer.borderColor = UIColor(white: 1, alpha: 0.25).cgColor
        glyph.tintColor = .white
        glyph.contentMode = .center
        glyph.frame = bounds
        addSubview(glyph)
        accessibilityElementsHidden = true
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    /// Grows a little and brightens its rim while the bubble sits on it.
    func setSnapped(_ snapped: Bool, animated: Bool) {
        let apply = {
            self.transform = snapped ? CGAffineTransform(scaleX: 1.15, y: 1.15) : .identity
            self.layer.borderColor = UIColor(white: 1, alpha: snapped ? 0.9 : 0.25).cgColor
        }
        if animated {
            UIView.animate(withDuration: 0.18, delay: 0, options: [.beginFromCurrentState], animations: apply)
        } else {
            apply()
        }
    }
}

/// The drag-to-hide rules: the target waits 300 ms, the bubble snaps within 64 pt and lets go outside it.
struct HideDrag {
    static let showAfter: TimeInterval = 0.3
    static let snapRadius: CGFloat = 64

    enum Change { case none, snapped, released }

    private(set) var snapped = false

    static func targetVisible(draggedFor duration: TimeInterval) -> Bool { duration >= showAfter }

    /// Where the target sits: bottom centre of the host.
    static func targetCenter(in bounds: CGRect) -> CGPoint {
        CGPoint(x: bounds.midX, y: bounds.maxY - 88)
    }

    mutating func move(bubble: CGPoint, target: CGPoint) -> Change {
        let inside = hypot(bubble.x - target.x, bubble.y - target.y) <= Self.snapRadius
        defer { snapped = inside }
        return inside == snapped ? .none : (inside ? .snapped : .released)
    }
}

/// The two small windows the bubble borrows while it is held: the peek card and the hide target.
final class BubbleOverlays {
    private var peekWindow: UIWindow?
    private var peekCard: PeekCardView?
    private var peekFailures: [BugeyeFailure] = []
    private var targetWindow: UIWindow?
    private var targetView: HideTargetView?

    static var level: UIWindow.Level { UIWindow.Level(rawValue: UIWindow.Level.statusBar.rawValue - 1) }

    var isPeeking: Bool { peekWindow != nil }

    private var reduceMotion: Bool { UIAccessibility.isReduceMotionEnabled }

    private func makeWindow(in host: PresentationHost, frame: CGRect, content: UIView) -> UIWindow {
        let window = host.makeWindow(UIWindow.self)
        window.windowLevel = Self.level
        window.backgroundColor = .clear
        window.isUserInteractionEnabled = false
        window.frame = frame
        let controller = UIViewController()
        controller.view.backgroundColor = .clear
        content.frame.origin = .zero
        controller.view.addSubview(content)
        window.rootViewController = controller
        window.isHidden = false
        return window
    }

    // MARK: Peek

    /// Opens the card beside the bubble, on the side with room.
    func showPeek(failures: [BugeyeFailure], bubbleCenter: CGPoint, in host: PresentationHost) {
        closePeek(animated: false)
        let bounds = host.bounds
        let gap = BubbleGeometry.diameter / 2 + 10
        let onRight = bubbleCenter.x < bounds.midX
        let room = onRight ? bounds.maxX - bubbleCenter.x - gap - 8 : bubbleCenter.x - gap - bounds.minX - 8
        let card = PeekCardView(failures: failures, traits: host.keyWindow?.traitCollection ?? .current, maxWidth: room)
        let size = card.bounds.size
        let x = onRight ? bubbleCenter.x + gap : bubbleCenter.x - gap - size.width
        let y = min(max(bubbleCenter.y - size.height / 2, bounds.minY + 56), bounds.maxY - size.height - 40)
        let frame = CGRect(origin: CGPoint(x: x, y: y), size: size)
        let window = makeWindow(in: host, frame: frame, content: card)
        peekWindow = window
        peekCard = card
        peekFailures = failures

        card.alpha = 0
        let anchor = CGPoint(x: bubbleCenter.x - frame.minX, y: bubbleCenter.y - frame.minY)
        card.transform = reduceMotion ? .identity : PanelMotion.scale(0.85, about: anchor, in: size)
        let animator = UIViewPropertyAnimator(duration: 0.3, dampingRatio: 0.9) {
            card.alpha = 1
            card.transform = .identity
        }
        animator.startAnimation()
    }

    /// The failure under a point in host coordinates, if any.
    func failure(at point: CGPoint) -> BugeyeFailure? {
        guard let index = rowIndex(at: point), peekFailures.indices.contains(index) else { return nil }
        return peekFailures[index]
    }

    func highlightPeek(at point: CGPoint) { peekCard?.highlight(rowIndex(at: point)) }

    private func rowIndex(at point: CGPoint) -> Int? {
        guard let window = peekWindow, let card = peekCard else { return nil }
        return card.row(at: CGPoint(x: point.x - window.frame.minX, y: point.y - window.frame.minY))
    }

    func closePeek(animated: Bool = true) {
        guard let window = peekWindow, let card = peekCard else { return }
        peekWindow = nil
        peekCard = nil
        peekFailures = []
        let finish = { window.isHidden = true }
        if animated {
            UIView.animate(withDuration: 0.12, animations: { card.alpha = 0 }, completion: { _ in finish() })
        } else {
            finish()
        }
    }

    // MARK: Hide target

    func showTarget(in host: PresentationHost) {
        guard targetWindow == nil else { return }
        let view = HideTargetView(frame: .zero)
        let center = HideDrag.targetCenter(in: host.bounds)
        let side = HideTargetView.diameter
        let frame = CGRect(x: center.x - side / 2, y: center.y - side / 2, width: side, height: side)
        targetWindow = makeWindow(in: host, frame: frame, content: view)
        targetView = view
        view.alpha = 0
        if !reduceMotion { view.transform = CGAffineTransform(scaleX: 0.8, y: 0.8) }
        UIView.animate(withDuration: 0.15) {
            view.alpha = 1
            view.transform = .identity
        }
    }

    func setTargetSnapped(_ snapped: Bool) { targetView?.setSnapped(snapped, animated: !reduceMotion) }

    func hideTarget(animated: Bool = true) {
        guard let window = targetWindow, let view = targetView else { return }
        targetWindow = nil
        targetView = nil
        if animated {
            UIView.animate(
                withDuration: 0.15, animations: { view.alpha = 0 }, completion: { _ in window.isHidden = true })
        } else {
            window.isHidden = true
        }
    }
}
