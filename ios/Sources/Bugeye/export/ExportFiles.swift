import Foundation

/// Where exported files are written before the share sheet takes them, and what they are called.
enum ExportFiles {
    static var directory: URL {
        FileManager.default.temporaryDirectory.appendingPathComponent("bugeye-exports", isDirectory: true)
    }

    /// `<app-name>-<yyyyMMdd-HHmmss>.<ext>`; characters that do not belong in a file name become `-`.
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

    /// Writes `data` as `<directory>/<uuid>/<name>`, creating folders as needed. Each export gets a
    /// folder of its own, so one export never deletes the file another share sheet is still sending.
    /// The caller removes it with ``discard(_:in:)`` when the share is over.
    static func write(_ data: Data, named name: String, in directory: URL = ExportFiles.directory) throws -> URL {
        let url = try makeSlot(named: name, in: directory)
        try data.write(to: url, options: [.atomic, .completeFileProtection])
        return url
    }

    /// Like ``write(_:named:in:)``, but `body` writes the file through the handle it is given, so a
    /// large export never has to exist in memory whole. The file is closed afterwards. When `body`
    /// or the disk fails, the folder is removed and the error is thrown.
    static func write(named name: String, in directory: URL = ExportFiles.directory,
                      _ body: (FileHandle) throws -> Void) throws -> URL {
        let url = try makeSlot(named: name, in: directory)
        do {
            guard FileManager.default.createFile(atPath: url.path, contents: nil,
                                                 attributes: [.protectionKey: FileProtectionType.complete]) else {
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

    /// Creates the folder for one export and returns where its file goes (the file itself is not created).
    static func makeSlot(named name: String, in directory: URL = ExportFiles.directory) throws -> URL {
        let folder = directory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder.appendingPathComponent(name)
    }

    /// Deletes the folder an export was written to, and nothing else: a file that is not directly
    /// inside a folder of `directory` is left alone.
    static func discard(_ file: URL, in directory: URL = ExportFiles.directory) {
        let folder = file.deletingLastPathComponent()
        guard folder.deletingLastPathComponent().standardizedFileURL.path == directory.standardizedFileURL.path else { return }
        try? FileManager.default.removeItem(at: folder)
    }

    /// Deletes everything left in `directory` by an earlier run (an export the app was killed
    /// during, or one whose share sheet never reported back).
    static func sweep(_ directory: URL = ExportFiles.directory) {
        try? FileManager.default.removeItem(at: directory)
    }
}
