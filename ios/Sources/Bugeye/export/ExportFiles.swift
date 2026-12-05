import Foundation

enum ExportFiles {
    static var directory: URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("bugeye-exports", isDirectory: true)
    }

    static func name(app: SessionManifest.App, at date: Date, extension ext: String) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyyMMdd-HHmmss"
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "._"))
        let raw = app.name ?? app.id
        let cleaned = String(String.UnicodeScalarView(raw.unicodeScalars.map { allowed.contains($0) ? $0 : "-" }))
        let name = cleaned.trimmingCharacters(in: CharacterSet(charactersIn: "-"))
        return "\(name.isEmpty ? "session" : name)-\(formatter.string(from: date)).\(ext)"
    }

    /// Each export gets its own folder, so one never deletes a file another share sheet is sending.
    static func write(_ data: Data, named name: String, in directory: URL = ExportFiles.directory) throws -> URL {
        let url = try makeSlot(named: name, in: directory)
        try data.write(to: url, options: [.atomic, .completeFileProtection])
        return url
    }

    static func write(
        named name: String, in directory: URL = ExportFiles.directory,
        _ body: (FileHandle) throws -> Void
    ) throws -> URL {
        let url = try makeSlot(named: name, in: directory)
        do {
            guard
                FileManager.default.createFile(
                    atPath: url.path, contents: nil,
                    attributes: [.protectionKey: FileProtectionType.complete])
            else {
                throw CocoaError(.fileWriteUnknown)
            }
            let handle = try FileHandle(forWritingTo: url)
            do {
                try body(handle)
                try handle.close()
            } catch {
                try? handle.close()
                throw error
            }
        } catch {
            discard(url, in: directory)
            throw error
        }
        return url
    }

    static func makeSlot(named name: String, in directory: URL = ExportFiles.directory) throws -> URL {
        let folder = directory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder.appendingPathComponent(name)
    }

    /// Deletes that export's folder only. A file not directly inside a folder of `directory` stays.
    static func discard(_ file: URL, in directory: URL = ExportFiles.directory) {
        let folder = file.deletingLastPathComponent()
        guard folder.deletingLastPathComponent().standardizedFileURL.path == directory.standardizedFileURL.path else {
            return
        }
        try? FileManager.default.removeItem(at: folder)
    }

    /// Clears leftovers of a run that was killed or whose share sheet never reported back.
    static func sweep(_ directory: URL = ExportFiles.directory) {
        try? FileManager.default.removeItem(at: directory)
    }
}
