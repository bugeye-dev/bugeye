import Bugeye
import SwiftUI
import UIKit

@main
struct BugeyeExampleApp: App {
    @UIApplicationDelegateAdaptor private var appDelegate: ExampleAppDelegate

    init() {
        if Demo.isOn {
            Demo.install()
            return
        }
        Bugeye.install {
            $0.badgeText = "Example"
            $0.probeHosts = ["httpbin.org"]
        }
        // Something for the Preferences tool to show.
        let defaults = UserDefaults.standard
        defaults.set(defaults.integer(forKey: "launch_count") + 1, forKey: "launch_count")
        defaults.set(Date(), forKey: "last_launch")
        if defaults.object(forKey: "display_name") == nil { defaults.set("Ada", forKey: "display_name") }
        Bugeye.setGlobalProperties(["app_version": "1.0", "environment": "example"])
        Bugeye.registerFlags([
            Flag(key: "new_layout", title: "New layout", summary: "Switches to the experimental layout."),
            Flag(key: "verbose_logging", title: "Verbose logging", defaultEnabled: true)
        ])
        Bugeye.setLinks([
            DevLink(title: "Example home", url: "bugeyeexample://home"),
            DevLink(title: "Example details", url: "bugeyeexample://details")
        ])
        SampleTools.register()
    }

    var body: some Scene {
        WindowGroup {
            if Demo.isOn { DemoShopView() } else { ContentView() }
        }
    }
}

/// Gives the SwiftUI app a scene delegate, which is where iOS delivers Home Screen quick actions.
final class ExampleAppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication, configurationForConnecting session: UISceneSession,
        options: UIScene.ConnectionOptions
    ) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: nil, sessionRole: session.role)
        configuration.delegateClass = ExampleSceneDelegate.self
        return configuration
    }
}

final class ExampleSceneDelegate: UIResponder, UIWindowSceneDelegate {
    // A cold launch from the quick action arrives here, not in performActionFor.
    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
        if let item = options.shortcutItem { Bugeye.handleQuickAction(item) }
    }

    func windowScene(
        _ windowScene: UIWindowScene, performActionFor shortcutItem: UIApplicationShortcutItem,
        completionHandler: @escaping (Bool) -> Void
    ) {
        completionHandler(Bugeye.handleQuickAction(shortcutItem))
    }
}
