import Foundation
import UIKit

/// `manifest.json` of a `.bugeye` bundle (`session-manifest.schema.json`).
struct SessionManifest: Encodable {
    struct App: Encodable, Equatable {
        var id: String
        var name: String?
        var version: String?
        var build: String?

        /// Read from the Info.plist of `bundle`.
        static func current(bundle: Bundle = .main) -> App {
            let info = bundle.infoDictionary ?? [:]
            func text(_ key: String) -> String? {
                (info[key] as? String).flatMap { $0.isEmpty ? nil : $0 }
            }
            return App(id: bundle.bundleIdentifier ?? "unknown",
                       name: text("CFBundleDisplayName") ?? text("CFBundleName"),
                       version: text("CFBundleShortVersionString"),
                       build: text("CFBundleVersion"))
        }
    }

    struct Device: Encodable, Equatable {
        var platform = "ios"
        var osVersion: String
        var model: String
        var locale: String?
        var timeZone: String?

        static func current() -> Device {
            Device(osVersion: UIDevice.current.systemVersion, model: machineIdentifier(),
                   locale: Locale.current.identifier, timeZone: TimeZone.current.identifier)
        }

        /// `utsname.machine` (`iPhone17,1`). On the simulator that is the Mac's CPU, so the
        /// simulated device's identifier is used instead when the simulator provides it.
        static func machineIdentifier() -> String {
            if let simulated = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"], !simulated.isEmpty {
                return simulated
            }
            var system = utsname()
            uname(&system)
            return withUnsafeBytes(of: &system.machine) { raw in
                String(decoding: raw.prefix { $0 != 0 }, as: UTF8.self)
            }
        }
    }

    var createdAt: Date
    var bugeyeVersion = Bugeye.version
    var app: App
    var device: Device
    var files: [String]
    var masked: Bool
    var notes: String?

    private enum Keys: String, CodingKey { case createdAt, bugeyeVersion, app, device, files, masked, notes }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(SpecJSON.milliseconds(createdAt), forKey: .createdAt)
        try c.encode(bugeyeVersion, forKey: .bugeyeVersion)
        try c.encode(app, forKey: .app)
        try c.encode(device, forKey: .device)
        try c.encode(files, forKey: .files)
        try c.encode(masked, forKey: .masked)
        if let notes, !notes.isEmpty { try c.encode(notes, forKey: .notes) }
    }
}
