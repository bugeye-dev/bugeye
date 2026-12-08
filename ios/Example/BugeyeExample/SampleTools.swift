import Bugeye
import Foundation
import SwiftUI

/// The example's own tools in Bugeye. Like every Bugeye call, these do nothing in App Store builds.
enum SampleTools {
    private static let prefs = UserDefaults(suiteName: "sample_tools") ?? .standard

    static func register() {
        Bugeye.registerSection("Account", icon: .person)
        Bugeye.registerSection("Orders", icon: .cart)
        Bugeye.registerSection("Design", icon: .image)

        // The test user signs in again on each launch.
        prefs.set(false, forKey: "signed-out")

        Bugeye.registerInfo("user-id", title: "User ID", section: "Account") {
            prefs.bool(forKey: "signed-out") ? nil : "u-2048"
        }
        Bugeye.registerInfo("push-token", title: "Push token", section: "Account", secret: true) {
            "apns:7c41e0b2-sample-token-9f3a"
        }
        Bugeye.registerAction(
            "log-out", title: "Log out test user", section: "Account",
            confirm: "Signs the test user out of the example.", destructive: true
        ) {
            prefs.set(true, forKey: "signed-out")
            return "Signed out"
        }

        Bugeye.registerChoice(
            "env", title: "Environment", options: ["Prod", "Staging", "Local"],
            note: "Takes effect on the next launch.",
            current: { prefs.string(forKey: "env") ?? "Prod" }
        ) { option in
            prefs.set(option, forKey: "env")
        }

        Bugeye.registerForm(
            "reschedule", title: "Reschedule order", section: "Orders", submitLabel: "Reschedule",
            fields: [
                .text("order", label: "Order ID", placeholder: "ord-1042", required: true),
                .dateTime("when", label: "New time", required: true),
                .choice("reason", label: "Reason", options: ["Customer asked", "Out of stock", "Courier delay"]),
                .toggle("notify", label: "Notify the customer", default: true)
            ]
        ) { values in
            let body = try JSONSerialization.data(withJSONObject: values, options: [.sortedKeys])
            return .success("Moved \(values["order"] ?? "")", body: String(decoding: body, as: UTF8.self))
        }
        // Shows on the GET /get call in Network.
        Bugeye.registerCallAction(
            "reschedule-from-call", title: "Reschedule this order", form: "reschedule",
            matches: { $0.url.path == "/get" }
        ) { call in
            let order = URLComponents(url: call.url, resolvingAgainstBaseURL: false)?
                .queryItems?.first { $0.name == "order" }?.value
            return ["order": order ?? "ord-1042"]
        }

        Bugeye.registerSessionData("cart", title: "Cart") {
            #"{"items":[{"sku":"tea-sampler","qty":2,"price":1299}],"coupon":"WINTER24","total":2598}"#
        }

        #if DEBUG
            Bugeye.registerScreen("palette", title: "Colour palette", section: "Design") { scope in
                Palette(scope: scope)
            }
        #endif
    }
}

#if DEBUG
    private struct Palette: View {
        let scope: BugeyeScreenScope

        private let swatches: [(name: String, hex: UInt32)] = [
            ("Teal", 0x2DD4BF), ("Indigo", 0x4F46E5), ("Amber", 0xF59E0B), ("Rose", 0xE11D48), ("Slate", 0x334155)
        ]

        var body: some View {
            List {
                Section {
                    ForEach(swatches, id: \.name) { swatch in
                        Button {
                            scope.showMessage("\(swatch.name) #\(String(format: "%06X", swatch.hex))")
                        } label: {
                            HStack(spacing: 12) {
                                RoundedRectangle(cornerRadius: 10).fill(color(swatch.hex)).frame(width: 48, height: 48)
                                Text(swatch.name).font(.headline).foregroundStyle(.primary)
                            }
                        }
                    }
                } header: {
                    Text("Tap a colour to see its hex.")
                }
            }
        }

        private func color(_ hex: UInt32) -> Color {
            Color(
                red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255,
                blue: Double(hex & 0xFF) / 255)
        }
    }
#endif
