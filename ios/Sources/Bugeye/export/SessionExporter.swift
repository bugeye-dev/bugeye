import Foundation

struct SessionExportOptions {
    var notes: String?
    var screenshot: Data?
    /// True writes the network capture and events unmasked, and `masked: false` in the manifest.
    var includeSecrets = false
    /// For an AI agent: free text is masked too, and the app's own data is left out.
    var forAgent = false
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

struct SessionExporter {
    var app = SessionManifest.App.current()
    var device = SessionManifest.Device.current()
    var clock: () -> Date = Date.init
    var outputDirectory = ExportFiles.directory

    func export(_ snapshot: SessionSnapshot, options: SessionExportOptions) throws -> URL {
        let now = clock()
        let masked = !options.includeSecrets
        let freeText: (String) -> String = options.forAgent ? BridgeFreeText.mask : { $0 }
        var files: [String: Data] = try documents(for: snapshot, masked: masked, forAgent: options.forAgent)
        if let screenshot = options.screenshot { files["screenshot.png"] = screenshot }
        let manifest = SessionManifest(
            createdAt: now, app: app, device: device,
            files: (Array(files.keys) + [Self.harName]).sorted(),
            masked: masked, notes: options.notes)
        guard let manifestData = SpecFile.encodeDocument(format: "bugeye/session", body: manifest) else {
            throw SessionExportError.manifestFailed
        }

        // Manifest first, so a reader that stops early still finds it. The HAR streams entry by entry.
        return try ExportFiles.write(
            named: ExportFiles.name(app: app, at: now, extension: "bugeye"),
            in: outputDirectory
        ) { handle in
            let writer = ZipArchive.Writer(handle: handle, modified: now)
            try writer.addEntry(name: "manifest.json", data: manifestData)
            for name in (Array(files.keys) + [Self.harName]).sorted() {
                if name == Self.harName {
                    try writer.addEntry(name: name) { sink in
                        try HarExporter(masked: masked, freeText: freeText).write(snapshot.exchanges, to: sink)
                    }
                } else {
                    try writer.addEntry(name: name, data: files[name] ?? Data())
                }
            }
            try writer.finish()
        }
    }

    private static let harName = "network.har"

    func documents(for snapshot: SessionSnapshot, masked: Bool, forAgent: Bool = false) throws -> [String: Data] {
        var files: [String: Data] = [:]
        files["events.json"] = try EventsExporter(masked: masked).data(events: snapshot.events)
        let encoder = SpecJSON.makeEncoder()
        files["crashes.jsonl"] = SpecFile.encodeLines(
            format: "bugeye/crash-log",
            lines: snapshot.crashes.reversed().compactMap {
                try? encoder.encode(forAgent ? BridgeFreeText.masked($0.capped()) : $0.capped())
            })
        // Written as stored: masked, without the auth token.
        files["web-trail.json"] = SpecFile.encodeDocument(
            format: "bugeye/web-trail",
            body: WebTrailDocument(visits: snapshot.webVisits.reversed().map(\.persistable)))
        files["launch-stats.json"] = SpecFile.encodeDocument(
            format: "bugeye/launch-stats",
            body: LaunchStatsDocument(samples: snapshot.launchSamples))
        files["flags.json"] = SpecFile.encodeDocument(
            format: "bugeye/flags", body: FlagsDocument(overrides: snapshot.flagOverrides))
        // A masked export masks the rules too: "Mock this call" copies real response bodies into them.
        files["mock-rules.json"] = SpecFile.encodeDocument(
            format: "bugeye/mock-rules",
            body: MockRulesDocument(rules: masked ? snapshot.mockRules.map { $0.masked() } : snapshot.mockRules))
        if !forAgent { files[AppDataExporter.fileName] = AppDataExporter.data(for: snapshot.tools, masked: masked) }
        return files
    }
}
