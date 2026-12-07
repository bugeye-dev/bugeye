import UIKit

/// The floating button: a dark disc with the accent ring, and a badge when failures arrive.
final class BubbleView: UIButton {
    private let badge = UILabel()
    private(set) var failureCount = 0
    private var accent = UIColor.white

    init(accent: UIColor, badgeText: String?) {
        let diameter = BubbleGeometry.diameter
        super.init(frame: CGRect(x: 0, y: 0, width: diameter, height: diameter))
        self.accent = accent
        backgroundColor = Self.fill.withAlphaComponent(Self.restingAlpha)
        layer.cornerRadius = diameter / 2
        layer.borderWidth = 1
        layer.borderColor = restingRing.cgColor
        layer.shadowColor = UIColor.black.cgColor
        layer.shadowOpacity = 0.35
        layer.shadowRadius = 6
        layer.shadowOffset = CGSize(width: 0, height: 2)

        let icon = UILabel()
        icon.text = "{ }"
        icon.font = .monospacedSystemFont(ofSize: 15, weight: .bold)
        icon.textColor = accent

        let label = UILabel()
        label.text = badgeText
        label.isHidden = badgeText?.isEmpty ?? true
        label.font = .systemFont(ofSize: 9, weight: .semibold)
        label.textColor = .white

        let stack = UIStackView(arrangedSubviews: [icon, label])
        stack.axis = .vertical
        stack.alignment = .center
        stack.spacing = 0
        stack.isUserInteractionEnabled = false
        stack.translatesAutoresizingMaskIntoConstraints = false
        addSubview(stack)
        NSLayoutConstraint.activate([
            stack.centerXAnchor.constraint(equalTo: centerXAnchor),
            stack.centerYAnchor.constraint(equalTo: centerYAnchor)
        ])

        badge.font = .systemFont(ofSize: 11, weight: .bold)
        badge.textColor = .white
        badge.textAlignment = .center
        badge.backgroundColor = Self.errorColor
        badge.layer.borderColor = UIColor(red: 0.07, green: 0.07, blue: 0.09, alpha: 1).cgColor
        badge.layer.borderWidth = 2
        badge.layer.masksToBounds = true
        badge.isHidden = true
        badge.isUserInteractionEnabled = false
        addSubview(badge)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    static var errorColor: UIColor { UIColor(BugeyeTheme.danger) }

    private static let fill = UIColor(red: 0.07, green: 0.07, blue: 0.09, alpha: 1)
    private static let restingAlpha: CGFloat = 0.92

    /// Opaque while dragged, so the hide target's × never shows through.
    var isCarried = false {
        didSet { backgroundColor = Self.fill.withAlphaComponent(isCarried ? 1 : Self.restingAlpha) }
    }

    private var restingRing: UIColor { accent.withAlphaComponent(0.8) }

    /// "9+" past nine.
    static func badgeText(for count: Int) -> String { count > 9 ? "9+" : "\(count)" }

    /// Eases the ring to the error colour and pops the badge in the first time; nothing loops.
    func showFailures(_ count: Int, animated: Bool) {
        let wasShowing = failureCount > 0
        failureCount = count
        let ring = count > 0 ? Self.errorColor : restingRing
        if animated {
            let fade = CABasicAnimation(keyPath: "borderColor")
            fade.fromValue = layer.borderColor
            fade.toValue = ring.cgColor
            fade.duration = 0.2
            layer.add(fade, forKey: "ring")
        }
        layer.borderColor = ring.cgColor
        layer.borderWidth = count > 0 ? 2 : 1

        guard count > 0 else {
            badge.isHidden = true
            return
        }
        badge.text = Self.badgeText(for: count)
        let width = max(20, badge.intrinsicContentSize.width + 10)
        badge.frame = CGRect(x: bounds.width - width + 6, y: -6, width: width, height: 20)
        badge.layer.cornerRadius = 10
        badge.isHidden = false
        if !wasShowing, animated {
            badge.transform = CGAffineTransform(scaleX: 0.01, y: 0.01)
            UIView.animate(
                withDuration: 0.4, delay: 0, usingSpringWithDamping: 0.6, initialSpringVelocity: 0
            ) { self.badge.transform = .identity }
        } else {
            badge.transform = .identity
        }
    }

    override var accessibilityLabel: String? {
        get {
            failureCount > 0
                ? "Bugeye, \(failureCount) new \(failureCount == 1 ? "failure" : "failures")" : "Bugeye"
        }
        set {}
    }
}
