import Bugeye
import SwiftUI

@main
struct BugeyeExampleApp: App {
    init() {
        Bugeye.install {
            $0.badgeText = "Example"
            $0.probeHosts = ["httpbin.org"]
        }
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
