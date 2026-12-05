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

    /// Writes `data` under `name` in `directory`, creating it when needed. Earlier exports are
    /// deleted first: an unmasked export holds secrets and must not outlive the share it was made for.
    static func write(_ data: Data, named name: String, in directory: URL = ExportFiles.directory) throws -> URL {
        let fileManager = FileManager.default
        if let old = try? fileManager.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil) {
            for file in old { try? fileManager.removeItem(at: file) }
        }
        try fileManager.createDirectory(at: directory, withIntermediateDirectories: true)
        let url = directory.appendingPathComponent(name)
        try data.write(to: url, options: [.atomic, .completeFileProtection])
        return url
    }
}
