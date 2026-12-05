import Foundation

/// What the tester chose in the Share session sheet.
struct SessionExportOptions {
    var notes: String?
    /// PNG of the app as it looked before the tools opened; nil leaves the screenshot out.
    var screenshot: Data?
    /// True writes the network capture and events unmasked, and `masked: false` in the manifest.
    var includeSecrets = false
}

enum SessionExportError: Error, LocalizedError {
    case manifestFailed

    var errorDescription: String? {
        switch self {
        case .manifestFailed: return "the manifest could not be written"
        }
    }
}

extension ZipArchive.Failure: LocalizedError {
    var errorDescription: String? {
        switch self {
        case .tooLarge: return "the session is too large for one .bugeye file"
        }
    }
}

/// Builds a `.bugeye` bundle: a zip of `manifest.json` and the session's spec documents.
struct SessionExporter {
    var app = SessionManifest.App.current()
    var device = SessionManifest.Device.current()
    var clock: () -> Date = Date.init
    /// Where finished bundles go, each in a folder of its own (see ``ExportFiles``).
    var outputDirectory = ExportFiles.directory

    /// Writes the bundle and returns its URL, `<app-name>-<yyyyMMdd-HHmmss>.bugeye`.
    func export(_ snapshot: SessionSnapshot, options: SessionExportOptions) throws -> URL {
        let now = clock()
        var files: [String: Data] = try documents(for: snapshot, masked: !options.includeSecrets)
        if let screenshot = options.screenshot { files["screenshot.png"] = screenshot }
        let manifest = SessionManifest(createdAt: now, app: app, device: device, files: files.keys.sorted(),
                                       masked: !options.includeSecrets, notes: options.notes)
        guard let manifestData = SpecFile.encodeDocument(format: "bugeye/session", body: manifest) else {
            throw SessionExportError.manifestFailed
        }
        files["manifest.json"] = manifestData

        // The manifest first, so a reader that stops early still finds it.
        let entries = (["manifest.json"] + files.keys.filter { $0 != "manifest.json" }.sorted())
            .map { ZipArchive.Entry(name: $0, data: files[$0] ?? Data()) }
        let data = try ZipArchive.data(for: entries, modified: now)
        return try ExportFiles.write(data, named: ExportFiles.name(app: app, at: now, extension: "bugeye"),
                                     in: outputDirectory)
    }

    // MARK: - Documents

    /// The bundle's spec documents by file name (everything except the manifest and screenshot).
    func documents(for snapshot: SessionSnapshot, masked: Bool) throws -> [String: Data] {
        var files: [String: Data] = [:]
        files["network.har"] = try HarExporter(masked: masked).data(for: snapshot.exchanges)
        files["events.json"] = try EventsExporter(masked: masked).data(events: snapshot.events, sdkEvents: snapshot.sdkEvents)
        let encoder = SpecJSON.makeEncoder()
        files["crashes.jsonl"] = SpecFile.encodeLines(format: "bugeye/crash-log",
                                                      lines: snapshot.crashes.reversed().compactMap { try? encoder.encode($0.capped()) })
        // The web trail is always written the way it is stored: masked, without the auth token.
        files["web-trail.json"] = SpecFile.encodeDocument(format: "bugeye/web-trail",
                                                          body: WebTrailDocument(visits: snapshot.webVisits.reversed().map(\.persistable)))
        files["launch-stats.json"] = SpecFile.encodeDocument(format: "bugeye/launch-stats",
                                                             body: LaunchStatsDocument(samples: snapshot.launchSamples))
        files["flags.json"] = SpecFile.encodeDocument(format: "bugeye/flags", body: FlagsDocument(overrides: snapshot.flagOverrides))
        // A masked export masks the rules too: "Mock this call" copies real response bodies into them.
        files["mock-rules.json"] = SpecFile.encodeDocument(format: "bugeye/mock-rules",
                                                           body: MockRulesDocument(rules: masked ? snapshot.mockRules.map { $0.masked() } : snapshot.mockRules))
        return files
    }
}
