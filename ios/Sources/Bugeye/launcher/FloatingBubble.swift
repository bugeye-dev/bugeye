import Combine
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
    private var bubble: BubbleView?
    private var host: PresentationHost?
    private var hiddenForThisLaunch = false
    private var idleTimer: Timer?
    private var orientationObserver: NSObjectProtocol?
    private var settling: UIViewPropertyAnimator?
    private var tracker = VelocityTracker()
    private var grab = CGPoint.zero
    private var tally = FailureTally(since: Date())
    private var toolsOpen = false
    private var failureFeed: AnyCancellable?
    private let overlays = BubbleOverlays()
    private var dragStart: TimeInterval = 0
    private var hideDrag = HideDrag()
    private var targetTimer: Timer?
    private var targetShown = false

    static let accessibilityIdentifier = "Bubble"
    /// Above the peek card and the hide target.
    static let windowLevel = UIWindow.Level.statusBar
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
        overlay.windowLevel = Self.windowLevel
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
        observeFailures()
        scheduleIdleFade()
    }

    /// Counts failures recorded while the tools are closed and shows them on the bubble.
    private func observeFailures() {
        tally = FailureTally(since: Date())
        failureFeed = Publishers.CombineLatest(TrafficLog.shared.$transactions, CrashLog.shared.$records)
            .throttle(for: .milliseconds(250), scheduler: DispatchQueue.main, latest: true)
            .sink { [weak self] calls, crashes in self?.noticeFailures(calls, crashes) }
    }

    private func noticeFailures(_ calls: [HttpExchange], _ crashes: [CrashEntry]) {
        let before = tally.count
        tally.observe(Failures.found(calls: calls, crashes: crashes), counting: !toolsOpen)
        guard tally.count != before else { return }
        bubble?.showFailures(tally.count, animated: !toolsOpen)
        wake()
        scheduleIdleFade()
    }

    /// Hidden while the tools are on screen, or it would sit on top of them.
    func setHiddenWhileToolsVisible(_ hidden: Bool, animated: Bool = false) {
        guard !hiddenForThisLaunch else { return }
        window?.isHidden = hidden
        toolsOpen = hidden
        if hidden {
            // Whatever failed before this moment has been seen.
            noticeFailures(TrafficLog.shared.transactions, CrashLog.shared.records)
            tally.clear()
            bubble?.showFailures(0, animated: false)
            return
        }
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
        failureFeed = nil
        targetTimer?.invalidate()
        overlays.closePeek(animated: false)
        overlays.hideTarget(animated: false)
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

    private func makeBubble() -> BubbleView {
        let view = BubbleView(accent: UIColor(BugeyeTheme.accent), badgeText: BugeyeHub.config.badgeText)
        view.addTarget(self, action: #selector(handleTap), for: .touchUpInside)
        view.addGestureRecognizer(UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:))))
        let longPress = UILongPressGestureRecognizer(target: self, action: #selector(handleLongPress(_:)))
        longPress.minimumPressDuration = 0.35
        longPress.allowableMovement = 10
        view.addGestureRecognizer(longPress)

        view.isAccessibilityElement = true
        view.accessibilityTraits = .button
        view.accessibilityIdentifier = Self.accessibilityIdentifier
        view.accessibilityCustomActions = [
            UIAccessibilityCustomAction(name: "Hide until restart") { [weak self] _ in
                self?.hideForThisLaunch()
                return true
            }
        ]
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
            let now = ProcessInfo.processInfo.systemUptime
            tracker.reset()
            tracker.add(point, at: now)
            dragStart = now
            hideDrag = HideDrag()
            targetShown = false
            targetTimer?.invalidate()
            targetTimer = Timer.scheduledTimer(withTimeInterval: HideDrag.showAfter, repeats: false) { [weak self] _ in
                self?.showHideTarget()
            }
            bubble.isCarried = true
            setLifted(true)
        case .changed:
            tracker.add(point, at: ProcessInfo.processInfo.systemUptime)
            let free = CGPoint(x: point.x - grab.x, y: point.y - grab.y)
            follow(free, window: window)
        case .ended, .cancelled:
            targetTimer?.invalidate()
            if gesture.state == .ended, hideDrag.snapped {
                dropOnTarget(window, bubble)
                return
            }
            bubble.isCarried = false
            overlays.hideTarget()
            targetShown = false
            let velocity = gesture.state == .ended ? tracker.velocity(at: ProcessInfo.processInfo.systemUptime) : .zero
            settle(window, bubble, velocity: velocity)
        default:
            break
        }
    }

    private func showHideTarget() {
        guard let host, window != nil else { return }
        targetShown = true
        overlays.showTarget(in: host)
    }

    /// The bubble follows the finger, or sits on the hide target while the finger is within reach of it.
    private func follow(_ free: CGPoint, window: UIWindow) {
        guard targetShown else {
            window.frame = Self.frame(centeredAt: free)
            return
        }
        let target = HideDrag.targetCenter(in: sceneBounds)
        switch hideDrag.move(bubble: free, target: target) {
        case .snapped:
            Haptics.snap()
            overlays.setTargetSnapped(true)
            moveWindow(window, to: target)
        case .released:
            overlays.setTargetSnapped(false)
            moveWindow(window, to: free)
        case .none:
            if !hideDrag.snapped { window.frame = Self.frame(centeredAt: free) }
        }
    }

    private func moveWindow(_ window: UIWindow, to center: CGPoint) {
        guard !reduceMotion else {
            window.frame = Self.frame(centeredAt: center)
            return
        }
        UIView.animate(
            withDuration: 0.18, delay: 0, usingSpringWithDamping: 0.9, initialSpringVelocity: 0,
            options: [.beginFromCurrentState, .allowUserInteraction]
        ) { window.frame = Self.frame(centeredAt: center) }
    }

    /// Dropped on the target: the bubble goes until the app restarts.
    private func dropOnTarget(_ window: UIWindow, _ bubble: BubbleView) {
        let finish = { [weak self] in
            self?.overlays.hideTarget(animated: false)
            self?.hideForThisLaunch()
        }
        guard !reduceMotion else {
            finish()
            return
        }
        UIView.animate(
            withDuration: 0.18, delay: 0, options: .curveEaseIn,
            animations: {
                bubble.transform = CGAffineTransform(scaleX: 0.2, y: 0.2)
                bubble.alpha = 0
            }, completion: { _ in finish() })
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

    /// Carries the fling into a soft spring onto where it was heading, on the nearer edge.
    private func settle(_ window: UIWindow, _ bubble: BubbleView, velocity: CGPoint) {
        let target = BubbleGeometry.landing(
            from: window.center, velocity: velocity, in: sceneBounds, safeArea: safeArea)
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

    /// Holding without moving peeks at the last failures; sliding onto one and lifting opens it.
    @objc private func handleLongPress(_ gesture: UILongPressGestureRecognizer) {
        guard let window, let host else { return }
        let point = screenPoint(of: gesture, in: window)
        switch gesture.state {
        case .began:
            wake()
            Haptics.confirm()
            let failures = Failures.recent(
                calls: TrafficLog.shared.transactions, crashes: CrashLog.shared.records)
            overlays.showPeek(failures: failures, bubbleCenter: window.center, in: host)
        case .changed:
            overlays.highlightPeek(at: point)
        case .ended:
            let failure = overlays.failure(at: point)
            overlays.closePeek()
            scheduleIdleFade()
            if let failure {
                OverlayPresenter.shared.show(from: window.center, opening: failure.source)
            }
        case .cancelled, .failed:
            overlays.closePeek()
            scheduleIdleFade()
        default:
            break
        }
    }

    /// The scene's own bounds: reliable immediately, unlike a new window's.
    private var sceneBounds: CGRect {
        host?.bounds ?? UIScreen.main.bounds
    }

    /// The app's safe area, from a full-size window: the bubble's own is tiny and can be the key one.
    private var safeArea: UIEdgeInsets {
        switch host {
        case .window(let window)?: return window.safeAreaInsets
        case .scene(let scene)?:
            let full = scene.windows.filter { !$0.isHidden && $0.bounds.size == scene.coordinateSpace.bounds.size }
            return (full.first { $0.isKeyWindow } ?? full.first)?.safeAreaInsets ?? .zero
        case nil: return .zero
        }
    }

    private static func frame(centeredAt center: CGPoint) -> CGRect {
        CGRect(
            x: center.x - windowSide / 2, y: center.y - windowSide / 2,
            width: windowSide, height: windowSide)
    }

    private func snappedToEdge(_ center: CGPoint, in bounds: CGRect) -> CGPoint {
        BubbleGeometry.landing(from: center, in: bounds, safeArea: safeArea)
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
            guard let self, self.tally.count == 0 else { return }
            UIView.animate(withDuration: 0.3) { self.bubble?.alpha = Self.idleAlpha }
        }
    }
}
