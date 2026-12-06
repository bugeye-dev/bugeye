import Bugeye
import SwiftUI

struct ContentView: View {
    @StateObject private var model = ExampleModel()
    @State private var showsWeb = false

    var body: some View {
        NavigationView {
            List {
                Section("Network") {
                    Button("GET /get") { model.fetch("get") }
                    Button("Error: 500") { model.fetch("status/500") }
                    Button("Redirect twice") { model.fetch("redirect/2") }
                    Text(model.lastResult).font(.footnote).foregroundColor(.secondary)
                }
                Section("Analytics") {
                    Button("Log event") { model.logEvent() }
                }
                Section("Crashes and freezes") {
                    Button("Leave breadcrumb") { Bugeye.leaveBreadcrumb("tapped the breadcrumb button") }
                    Button("Log error") { model.logError() }
                    Button("Freeze the main thread for 3 s") { model.freeze() }
                }
                Section("Flags") {
                    Text("New layout is \(model.newLayout ? "on" : "off")")
                    Text("Flip it in Bugeye, under Flags.").font(.footnote).foregroundColor(.secondary)
                }
                Section("Web") {
                    Button("Open a tracked web view") { showsWeb = true }
                }
                Section("Bugeye") {
                    Button("Open Bugeye") { Bugeye.open() }
                    Text("Shake the device, or press Ctrl+Cmd+Z in the simulator, to open it too.")
                        .font(.footnote).foregroundColor(.secondary)
                }
            }
            .navigationTitle("Bugeye example")
            // The first screen is on screen, so launch timing can stop its clock.
            .onAppear { Bugeye.markFullyDrawn() }
            .sheet(isPresented: $showsWeb) { WebScreen() }
        }
        .navigationViewStyle(.stack)
    }
}

@MainActor
final class ExampleModel: ObservableObject {
    @Published var lastResult = "No request yet"
    @Published var newLayout = Bugeye.isEnabled("new_layout")
    private var observation: FlagsObservation?

    init() {
        observation = Bugeye.addFlagsListener { [weak self] enabled in
            MainActor.assumeIsolated { self?.newLayout = enabled.contains("new_layout") }
        }
    }

    func fetch(_ path: String) {
        Bugeye.leaveBreadcrumb("fetch \(path)")
        let url = URL(string: "https://httpbin.org/\(path)")!
        URLSession.shared.dataTask(with: url) { _, response, error in
            let status = (response as? HTTPURLResponse)?.statusCode
            DispatchQueue.main.async {
                if let error {
                    self.lastResult = "Failed: \(error.localizedDescription)"
                    Bugeye.logError(error, outcome: .suppressed)
                } else {
                    self.lastResult = "/\(path) answered \(status ?? 0)"
                }
            }
        }.resume()
    }

    func logEvent() {
        Bugeye.logEvent(
            "button_tapped",
            properties: ["screen": "home", "count": 1, "price": 19.99, "premium": true, "tags": ["a", "b"]],
            category: "example",
            deliveries: [
                EventDelivery(destination: "Console"),
                EventDelivery(destination: "Warehouse", status: .notSent, notes: ["Offline in the example"])
            ])
    }

    func logError() {
        struct SampleFailure: Error {}
        Bugeye.logError(SampleFailure(), outcome: .reported, message: "Sample failure")
    }

    func freeze() {
        let end = Date().addingTimeInterval(3)
        while Date() < end {}
    }
}
