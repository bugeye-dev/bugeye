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
    private var settling: UIViewPropertyAnimator?
    private var tracker = VelocityTracker()
    private var grab = CGPoint.zero

    static let accessibilityIdentifier = "Bubble"
    private static let positionKey = "bugeye.bubbleCenter"
    /// Bugeye's own defaults suite. The old key in standard defaults moves over once.
    private static let preferences: UserDefaults = {
        LegacyMigration.migratePreferences(keys: [positionKey])
        return BugeyeStorage.preferences
    }()
    private static let diameter = BubbleGeometry.diameter
    private static let windowSide: CGFloat = 68
    private static let idleAlpha: CGFloat = 0.45
    private static let liftScale: CGFloat = 1.06
    private static let restShadow: Float = 6
    private static let liftedShadow: Float = 14

    private init() {}

    func show(in host: PresentationHost) {
        guard window == nil, !hiddenForThisLaunch else { return }
        self.host = host
        BugeyeTheme.refreshAccent(keyWindow: host.keyWindow)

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

    /// Hidden while the tools are on screen, or it would sit on top of them.
    func setHiddenWhileToolsVisible(_ hidden: Bool, animated: Bool = false) {
        guard !hiddenForThisLaunch else { return }
        window?.isHidden = hidden
        guard !hidden else { return }
        if animated, !reduceMotion, let bubble {
            bubble.alpha = 0
            UIView.animate(withDuration: 0.15) { bubble.alpha = 1 }
        }
        scheduleIdleFade()
    }

    /// The bubble's centre in the host's coordinates, or nil when it is not on screen.
    var centre: CGPoint? { window?.center }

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
        // The app is portrait-locked today, but a scene resize would strand the bubble off-screen.
        orientationObserver = NotificationCenter.default.addObserver(
            forName: UIDevice.orientationDidChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            guard let self, let window = self.window else { return }
            window.frame = Self.frame(centeredAt: self.snappedToEdge(window.center, in: self.sceneBounds))
        }
    }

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

        let label = UILabel()
        label.text = BugeyeHub.config.badgeText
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

    @objc private func handleTap() {
        wake()
        if let centre {
            OverlayPresenter.shared.show(from: centre)
        } else {
            OverlayPresenter.shared.show()
        }
    }

    @objc private func handlePan(_ gesture: UIPanGestureRecognizer) {
        guard let window, let bubble else { return }
        wake()
        let point = screenPoint(of: gesture, in: window)
        switch gesture.state {
        case .began:
            interruptSettling()
            grab = CGPoint(x: point.x - window.center.x, y: point.y - window.center.y)
            tracker.reset()
            tracker.add(point, at: ProcessInfo.processInfo.systemUptime)
            setLifted(true)
        case .changed:
            tracker.add(point, at: ProcessInfo.processInfo.systemUptime)
            window.frame = Self.frame(centeredAt: CGPoint(x: point.x - grab.x, y: point.y - grab.y))
        case .ended, .cancelled:
            let velocity = gesture.state == .ended ? tracker.velocity(at: ProcessInfo.processInfo.systemUptime) : .zero
            settle(window, bubble, velocity: velocity)
        default:
            break
        }
    }

    /// The finger in the host's coordinates, which stay put while the window moves under it.
    private func screenPoint(of gesture: UIGestureRecognizer, in window: UIWindow) -> CGPoint {
        let local = gesture.location(in: window)
        return CGPoint(x: window.frame.origin.x + local.x, y: window.frame.origin.y + local.y)
    }

    private var reduceMotion: Bool { UIAccessibility.isReduceMotionEnabled }

    private func interruptSettling() {
        guard let settling, settling.state == .active else { return }
        settling.stopAnimation(false)
        settling.finishAnimation(at: .current)
        self.settling = nil
    }

    /// Lifts on pick-up: a slight scale and a deeper shadow. Skipped when motion is reduced.
    private func setLifted(_ lifted: Bool) {
        guard !reduceMotion, let bubble else { return }
        let shadow = CABasicAnimation(keyPath: "shadowRadius")
        shadow.fromValue = bubble.layer.shadowRadius
        shadow.toValue = lifted ? Self.liftedShadow : Self.restShadow
        shadow.duration = 0.12
        bubble.layer.add(shadow, forKey: "lift")
        bubble.layer.shadowRadius = CGFloat(lifted ? Self.liftedShadow : Self.restShadow)
        UIView.animate(withDuration: 0.12) {
            bubble.transform = lifted ? CGAffineTransform(scaleX: Self.liftScale, y: Self.liftScale) : .identity
        }
    }

    /// Carries the fling into a soft spring onto the projected edge.
    private func settle(_ window: UIWindow, _ bubble: UIView, velocity: CGPoint) {
        let target = BubbleGeometry.landing(from: window.center, velocity: velocity, in: sceneBounds)
        let finish = { [weak self] in
            self?.storeCenter(target)
            self?.scheduleIdleFade()
        }
        guard !reduceMotion else {
            window.frame = Self.frame(centeredAt: target)
            bubble.transform = .identity
            bubble.layer.shadowRadius = CGFloat(Self.restShadow)
            finish()
            return
        }
        let travel = CGPoint(x: target.x - window.center.x, y: target.y - window.center.y)
        let initial = CGVector(
            dx: abs(travel.x) > 1 ? min(max(velocity.x / travel.x, -12), 12) : 0,
            dy: abs(travel.y) > 1 ? min(max(velocity.y / travel.y, -12), 12) : 0)
        let animator = UIViewPropertyAnimator(
            duration: 0.45, timingParameters: UISpringTimingParameters(dampingRatio: 0.8, initialVelocity: initial))
        animator.addAnimations { window.frame = Self.frame(centeredAt: target) }
        animator.addCompletion { position in
            if position == .end { finish() }
        }
        settling = animator
        setLifted(false)
        animator.startAnimation()
    }

    @objc private func handleLongPress(_ gesture: UILongPressGestureRecognizer) {
        guard gesture.state == .began else { return }
        // Gone until the next launch, deliberately not persisted so it stays rediscoverable.
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        hideForThisLaunch()
    }

    /// The scene's own bounds: reliable immediately, unlike a new window's.
    private var sceneBounds: CGRect {
        host?.bounds ?? UIScreen.main.bounds
    }

    private static func frame(centeredAt center: CGPoint) -> CGRect {
        CGRect(
            x: center.x - windowSide / 2, y: center.y - windowSide / 2,
            width: windowSide, height: windowSide)
    }

    private func snappedToEdge(_ center: CGPoint, in bounds: CGRect) -> CGPoint {
        BubbleGeometry.landing(from: center, in: bounds)
    }

    private func storedCenter(in bounds: CGRect) -> CGPoint {
        let half = Self.diameter / 2
        let fallback = CGPoint(x: bounds.maxX - half - BubbleGeometry.margin, y: bounds.midY)
        guard let stored = Self.preferences.string(forKey: Self.positionKey) else { return fallback }
        let point = NSCoder.cgPoint(for: stored)
        // A stored position from a different device size (or a rotation) can land off-screen.
        guard bounds.insetBy(dx: half, dy: half).contains(point) else { return fallback }
        return point
    }

    private func storeCenter(_ center: CGPoint) {
        Self.preferences.set(NSCoder.string(for: center), forKey: Self.positionKey)
    }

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
