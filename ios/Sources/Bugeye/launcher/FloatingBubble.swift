import UIKit

final class BubbleWindow: UIWindow {
    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        guard let hit = super.hitTest(point, with: event) else { return nil }
        return hit === rootViewController?.view ? nil : hit
    }
}

final class FloatingBubble {
    static let shared = FloatingBubble()

    private var window: BubbleWindow?
    private var bubble: UIView?
    private var host: PresentationHost?
    private var hiddenForThisLaunch = false
    private var idleTimer: Timer?
    private var orientationObserver: NSObjectProtocol?

    /// For UI tests.
    static let accessibilityIdentifier = "Bubble"
    private static let positionKey = "bugeye.bubbleCenter"
    /// Bugeye's own defaults suite; the position older builds saved in the app's standard defaults moves over once.
    private static let preferences: UserDefaults = {
        LegacyMigration.migratePreferences(keys: [positionKey])
        return BugeyeStorage.preferences
    }()
    private static let diameter: CGFloat = 52
    /// Window side: the bubble plus room for its border and shadow.
    private static let windowSide: CGFloat = 68
    private static let margin: CGFloat = 8
    private static let idleAlpha: CGFloat = 0.45
    /// Keeps the bubble clear of the status bar and the home indicator.
    private static let topInset: CGFloat = 60
    private static let bottomInset: CGFloat = 44

    private init() {}

    // MARK: - Lifecycle

    func show(in host: PresentationHost) {
        guard window == nil, !hiddenForThisLaunch else { return }
        self.host = host

        let bubble = makeBubble()
        let center = snappedToEdge(storedCenter(in: sceneBounds), in: sceneBounds)

        let overlay = host.makeWindow(BubbleWindow.self)
        overlay.windowLevel = .statusBar
        overlay.backgroundColor = .clear
        overlay.frame = Self.frame(centeredAt: center)

        let container = UIViewController()
        container.view.backgroundColor = .clear
        container.view.isAccessibilityElement = false
        let inset = (Self.windowSide - Self.diameter) / 2
        bubble.frame = CGRect(x: inset, y: inset, width: Self.diameter, height: Self.diameter)
        container.view.addSubview(bubble)
        overlay.rootViewController = container
        overlay.isHidden = false

        self.bubble = bubble
        window = overlay
        observeOrientationChanges()
        scheduleIdleFade()
    }

    /// Hidden while the tools themselves are on screen — the bubble would sit on top of them.
    func setHiddenWhileToolsVisible(_ hidden: Bool) {
        guard !hiddenForThisLaunch else { return }
        window?.isHidden = hidden
        if !hidden { scheduleIdleFade() }
    }

    private func hideForThisLaunch() {
        hiddenForThisLaunch = true
        idleTimer?.invalidate()
        idleTimer = nil
        if let orientationObserver {
            NotificationCenter.default.removeObserver(orientationObserver)
            self.orientationObserver = nil
        }
        window?.isHidden = true
        window = nil
        bubble = nil
    }

    private func observeOrientationChanges() {
        guard orientationObserver == nil else { return }
        // The app is portrait-locked today, but a scene resize would otherwise strand the bubble
        // off-screen with no way back.
        orientationObserver = NotificationCenter.default.addObserver(
            forName: UIDevice.orientationDidChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            guard let self, let window = self.window else { return }
            window.frame = Self.frame(centeredAt: self.snappedToEdge(window.center, in: self.sceneBounds))
        }
    }

    // MARK: - Bubble

    private func makeBubble() -> UIView {
        let diameter = Self.diameter
        let view = UIButton(type: .custom)
        view.frame = CGRect(x: 0, y: 0, width: diameter, height: diameter)
        view.backgroundColor = UIColor(red: 0.07, green: 0.07, blue: 0.09, alpha: 0.92)
        view.layer.cornerRadius = diameter / 2
        view.layer.borderWidth = 1
        view.layer.borderColor = UIColor(BugeyeTheme.accent).withAlphaComponent(0.8).cgColor
        view.layer.shadowColor = UIColor.black.cgColor
        view.layer.shadowOpacity = 0.35
        view.layer.shadowRadius = 6
        view.layer.shadowOffset = CGSize(width: 0, height: 2)

        let icon = UILabel()
        icon.text = "{ }"
        icon.font = .monospacedSystemFont(ofSize: 15, weight: .bold)
        icon.textColor = UIColor(BugeyeTheme.accent)

        // The badge text tells builds apart at a glance.
        let label = UILabel()
        label.text = BugeyeConfig.shared.badgeText
        label.font = .systemFont(ofSize: 9, weight: .semibold)
        label.textColor = .white

        let stack = UIStackView(arrangedSubviews: [icon, label])
        stack.axis = .vertical
        stack.alignment = .center
        stack.spacing = 0
        stack.isUserInteractionEnabled = false
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            stack.centerYAnchor.constraint(equalTo: view.centerYAnchor)
        ])

        view.addTarget(self, action: #selector(handleTap), for: .touchUpInside)
        view.addGestureRecognizer(UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:))))
        let longPress = UILongPressGestureRecognizer(target: self, action: #selector(handleLongPress(_:)))
        longPress.minimumPressDuration = 0.6
        view.addGestureRecognizer(longPress)

        view.isAccessibilityElement = true
        view.accessibilityTraits = .button
        view.accessibilityLabel = "Bugeye"
        view.accessibilityIdentifier = Self.accessibilityIdentifier
        return view
    }

    // MARK: - Gestures

    @objc private func handleTap() {
        wake()
        OverlayPresenter.shared.show()
    }

    @objc private func handlePan(_ gesture: UIPanGestureRecognizer) {
        guard let window, let bubble else { return }
        wake()
        // The window itself moves — the bubble always fills it.
        let translation = gesture.translation(in: bubble)
        window.frame = Self.frame(centeredAt: CGPoint(x: window.center.x + translation.x,
                                                      y: window.center.y + translation.y))
        gesture.setTranslation(.zero, in: bubble)
        guard gesture.state == .ended || gesture.state == .cancelled else { return }
        let target = snappedToEdge(window.center, in: sceneBounds)
        UIView.animate(withDuration: 0.2) {
            window.frame = Self.frame(centeredAt: target)
        } completion: { _ in
            self.storeCenter(target)
            self.scheduleIdleFade()
        }
    }

    @objc private func handleLongPress(_ gesture: UILongPressGestureRecognizer) {
        guard gesture.state == .began else { return }
        // Gone until the next launch — deliberately not persisted, so it is always rediscoverable.
        // Shake, the profile row and the app-icon action all still work meanwhile.
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        hideForThisLaunch()
    }

    // MARK: - Placement

    /// The scene's own bounds — reliable immediately, unlike a freshly created window's bounds.
    private var sceneBounds: CGRect {
        host?.bounds ?? UIScreen.main.bounds
    }

    private static func frame(centeredAt center: CGPoint) -> CGRect {
        CGRect(x: center.x - windowSide / 2, y: center.y - windowSide / 2,
               width: windowSide, height: windowSide)
    }

    private func snappedToEdge(_ center: CGPoint, in bounds: CGRect) -> CGPoint {
        let half = Self.diameter / 2
        let minY = bounds.minY + half + Self.topInset
        let maxY = bounds.maxY - half - Self.bottomInset
        let clampedY = min(max(center.y, minY), max(minY, maxY))
        let leftX = bounds.minX + half + Self.margin
        let rightX = bounds.maxX - half - Self.margin
        return CGPoint(x: center.x < bounds.midX ? leftX : rightX, y: clampedY)
    }

    private func storedCenter(in bounds: CGRect) -> CGPoint {
        let half = Self.diameter / 2
        let fallback = CGPoint(x: bounds.maxX - half - Self.margin, y: bounds.midY)
        guard let stored = Self.preferences.string(forKey: Self.positionKey) else { return fallback }
        let point = NSCoder.cgPoint(for: stored)
        // A stored position from a different device size (or a rotation) can land off-screen.
        guard bounds.insetBy(dx: half, dy: half).contains(point) else { return fallback }
        return point
    }

    private func storeCenter(_ center: CGPoint) {
        Self.preferences.set(NSCoder.string(for: center), forKey: Self.positionKey)
    }

    // MARK: - Idle fade

    private func wake() {
        idleTimer?.invalidate()
        bubble?.alpha = 1
    }

    private func scheduleIdleFade() {
        idleTimer?.invalidate()
        idleTimer = Timer.scheduledTimer(withTimeInterval: 4, repeats: false) { [weak self] _ in
            UIView.animate(withDuration: 0.3) { self?.bubble?.alpha = Self.idleAlpha }
        }
    }
}
