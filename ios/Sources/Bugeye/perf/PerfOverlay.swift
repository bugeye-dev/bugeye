import UIKit
import Combine

final class PerfOverlay {
    static let shared = PerfOverlay()
    private static let enabledKey = "bugeye.performanceHUD"
    /// Queried by UI tests.
    static let accessibilityIdentifier = "PerfOverlay"

    private var window: BubbleWindow?
    private var label: UILabel?
    private var subscription: AnyCancellable?

    /// Bugeye's own defaults suite; the key the old builds put in the app's standard defaults moves over once.
    private static let preferences: UserDefaults = {
        LegacyMigration.migratePreferences(keys: [enabledKey])
        return BugeyeStorage.preferences
    }()

    private init() {}

    var isEnabled: Bool {
        get { Self.preferences.bool(forKey: Self.enabledKey) }
        set {
            Self.preferences.set(newValue, forKey: Self.enabledKey)
            if newValue {
                show()
            } else {
                hide()
            }
        }
    }

    /// At launch: brings the HUD back if it was left on.
    func restoreOnFirstActiveScene() {
        guard isEnabled else { return }
        OverlayPresenter.shared.onFirstActiveScene { [weak self] host in self?.show(in: host) }
    }

    private func show() {
        guard let host = PresentationHostResolver.live.resolve() else { return }
        show(in: host)
    }

    private func show(in host: PresentationHost) {
        guard window == nil else { return }
        // Scenes only: the HUD waits for the foreground-active one.
        if let scene = host.scene, scene.activationState != .foregroundActive { return }

        let label = UILabel()
        label.font = .monospacedDigitSystemFont(ofSize: 11, weight: .semibold)
        label.textColor = .white
        label.textAlignment = .center
        label.backgroundColor = UIColor(white: 0.05, alpha: 0.82)
        label.layer.cornerRadius = 9
        label.layer.masksToBounds = true
        label.isUserInteractionEnabled = true
        label.isAccessibilityElement = true
        label.accessibilityIdentifier = Self.accessibilityIdentifier
        label.addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(openTools)))

        let container = UIViewController()
        container.view.backgroundColor = .clear
        container.view.addSubview(label)

        let overlay = host.makeWindow(BubbleWindow.self)
        overlay.windowLevel = .statusBar
        overlay.backgroundColor = .clear
        overlay.rootViewController = container
        overlay.isHidden = false

        self.window = overlay
        self.label = label
        render(nil)

        let monitor = PerfMonitor.shared
        monitor.acquire()
        subscription = monitor.$history
            .receive(on: DispatchQueue.main)
            .sink { [weak self] history in self?.render(history.last) }
    }

    private func hide() {
        guard window != nil else { return }
        subscription = nil
        PerfMonitor.shared.release()
        window?.isHidden = true
        window = nil
        label = nil
    }

    private func render(_ sample: PerfMonitor.Sample?) {
        guard let label, let window else { return }
        if let sample {
            let fps = sample.fps.map { " · \($0) fps" } ?? ""
            label.text = String(format: "CPU %.0f%% · %.0f MB", sample.cpu, sample.footprintMB) + fps
            let struggling = sample.cpu > 90 || (sample.fps ?? 60) < 45
            label.textColor = struggling ? UIColor.orange : .white
        } else {
            label.text = "CPU –  · – MB"
        }
        // Top center, just under the status bar; resized to the text each second.
        let size = CGSize(width: label.intrinsicContentSize.width + 16, height: 18)
        let scene = window.windowScene
        let top = scene?.statusBarManager?.statusBarFrame.height ?? 44
        let bounds = scene?.coordinateSpace.bounds ?? UIScreen.main.bounds
        window.frame = CGRect(x: (bounds.width - size.width) / 2, y: top, width: size.width, height: size.height)
        label.frame = CGRect(origin: .zero, size: size)
    }

    @objc private func openTools() {
        OverlayPresenter.shared.show()
    }
}
