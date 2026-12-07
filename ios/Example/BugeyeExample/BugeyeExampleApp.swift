import Bugeye
import SwiftUI

@main
struct BugeyeExampleApp: App {
    init() {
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
    }

    var body: some Scene {
        WindowGroup { ContentView() }
    }
}
