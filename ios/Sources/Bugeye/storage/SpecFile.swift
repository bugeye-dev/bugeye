import Foundation

/// The file operations `SpecFile` writes with. Injectable so a test can see that every write goes
/// through a temp file and a rename.
struct SpecFileSystem {
    /// Writes `data` to a new file at the URL (the temp file).
    var writeTemp: (Data, URL) throws -> Void
    /// Atomically replaces the second URL with the first.
    var replace: (URL, URL) throws -> Void

    static let live = SpecFileSystem(
        writeTemp: { data, url in
            try data.write(to: url, options: [.completeFileProtectionUntilFirstUserAuthentication])
        },
        replace: { temp, target in
            guard Darwin.rename(temp.path, target.path) == 0 else {
                throw CocoaError(.fileWriteUnknown)
            }
        })
}

/// One spec data file: reads and writes by the rules in `spec/README.md`.
///
/// - A `version` newer than supported is read-only: nothing loads and the file is never overwritten.
/// - A file that does not parse is renamed to `<name>.unreadable-<epochMs>` and the store starts empty.
/// - Writes go to a temp file in the same directory, then an atomic rename.
/// - JSON Lines files may be appended to; any rewrite uses the temp-and-rename path.
///
/// Not thread-safe: use it from `BugeyeStorage.ioQueue`.
final class SpecFile {
    /// What reading a JSON document found.
    enum DocumentRead<Body> {
        case missing
        case newerVersion
        case unreadable
        case loaded(Body)
    }

    /// What reading a JSON Lines file found. `lines` are the raw record lines, header excluded.
    enum LinesRead {
        case missing
        case newerVersion
        case unreadable
        case loaded(lines: [Data])
    }

    static let supportedVersion = 1

    /// Called with the file's URL on every disk access (read, write, delete). Tests use it to assert
    /// that none happens on the main thread.
    static var accessObserver: ((URL) -> Void)?

    let url: URL
    let format: String
    private let fileSystem: SpecFileSystem
    private let clock: () -> Date
    /// True once the file's version is known to be newer than supported; every write is refused.
    private(set) var isReadOnly = false
    private var versionChecked = false

    init(url: URL, format: String, fileSystem: SpecFileSystem = .live, clock: @escaping () -> Date = Date.init) {
        self.url = url
        self.format = format
        self.fileSystem = fileSystem
        self.clock = clock
    }

    var exists: Bool { FileManager.default.fileExists(atPath: url.path) }

    // MARK: - JSON documents

    /// Reads `{format, version, ...body}`. A body that fails to decode as a whole makes the file unreadable.
    func readDocument<Body: Decodable>(_ type: Body.Type) -> DocumentRead<Body> {
        Self.accessObserver?(url)
        guard let data = try? Data(contentsOf: url) else { return .missing }
        versionChecked = true
        guard let object = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              object["format"] as? String == format,
              let version = Self.integer(object["version"]), version >= 1 else {
            return setAside()
        }
        if version > Self.supportedVersion {
            isReadOnly = true
            return .newerVersion
        }
        guard let body = try? SpecJSON.makeDecoder().decode(Body.self, from: data) else { return setAside() }
        return .loaded(body)
    }

    /// Writes `{format, version, ...body}`. Returns false when refused (newer file) or on failure.
    @discardableResult
    func writeDocument<Body: Encodable>(_ body: Body) -> Bool {
        guard let data = try? SpecJSON.makeEncoder().encode(Envelope(format: format, body: body)) else { return false }
        return replaceContents(with: data)
    }

    /// The bytes `writeDocument` would write for `body`, for documents that go into an export
    /// instead of onto disk.
    static func encodeDocument<Body: Encodable>(format: String, body: Body) -> Data? {
        try? SpecJSON.makeEncoder().encode(Envelope(format: format, body: body))
    }

    /// The bytes `rewrite(lines:)` would write: the header line, then one record per line.
    static func encodeLines(format: String, lines: [Data]) -> Data {
        let header = (try? SpecJSON.makeEncoder().encode(Header(format: format))) ?? Data()
        return joined(header: header, lines: lines)
    }

    // MARK: - JSON Lines

    /// Reads the header and the record lines. An unparseable header makes the whole file unreadable;
    /// a bad record line is the caller's to skip.
    func readLines() -> LinesRead {
        Self.accessObserver?(url)
        guard let data = try? Data(contentsOf: url) else { return .missing }
        versionChecked = true
        var lines = data.split(separator: 0x0A, omittingEmptySubsequences: true).map { Data($0) }
        guard !lines.isEmpty,
              let header = (try? JSONSerialization.jsonObject(with: lines.removeFirst())) as? [String: Any],
              header["format"] as? String == format,
              let version = Self.integer(header["version"]), version >= 1 else {
            return setAside()
        }
        if version > Self.supportedVersion {
            isReadOnly = true
            return .newerVersion
        }
        return .loaded(lines: lines)
    }

    /// Replaces the file with the header and `lines` (one record each, no newline), via temp and rename.
    @discardableResult
    func rewrite(lines: [Data]) -> Bool {
        replaceContents(with: Self.joined(header: headerLine, lines: lines))
    }

    /// Appends one record line. Creates the file, header first, when it is missing. A torn last line
    /// left by a crash is ended first so the new record starts on its own line.
    @discardableResult
    func append(line: Data) -> Bool {
        Self.accessObserver?(url)
        guard prepareToWrite() else { return false }
        guard exists else { return rewrite(lines: [line]) }
        do {
            let handle = try FileHandle(forUpdating: url)
            defer { try? handle.close() }
            let end = try handle.seekToEnd()
            var chunk = Data()
            if end > 0 {
                try handle.seek(toOffset: end - 1)
                if try handle.read(upToCount: 1) != Data([0x0A]) { chunk.append(0x0A) }
                try handle.seekToEnd()
            }
            chunk.append(line)
            chunk.append(0x0A)
            try handle.write(contentsOf: chunk)
            return true
        } catch {
            return false
        }
    }

    // MARK: - Removal

    /// Deletes the file. Refused for a newer-version file.
    func remove() {
        Self.accessObserver?(url)
        guard prepareToWrite() else { return }
        try? FileManager.default.removeItem(at: url)
    }

    // MARK: - Internals

    private var headerLine: Data {
        (try? SpecJSON.makeEncoder().encode(Header(format: format))) ?? Data()
    }

    private static func joined(header: Data, lines: [Data]) -> Data {
        var out = header
        out.append(0x0A)
        for line in lines {
            out.append(line)
            out.append(0x0A)
        }
        return out
    }

    private static func integer(_ value: Any?) -> Int? {
        guard let number = value as? NSNumber, CFGetTypeID(number) != CFBooleanGetTypeID() else { return nil }
        let integer = number.intValue
        return Double(integer) == number.doubleValue ? integer : nil
    }

    /// Writes through a temp file in the same directory, then renames it over the target.
    private func replaceContents(with data: Data) -> Bool {
        Self.accessObserver?(url)
        guard prepareToWrite() else { return false }
        let temp = url.deletingLastPathComponent()
            .appendingPathComponent(".\(url.lastPathComponent).tmp-\(UUID().uuidString)")
        do {
            try fileSystem.writeTemp(data, temp)
            try fileSystem.replace(temp, url)
            return true
        } catch {
            try? FileManager.default.removeItem(at: temp)
            return false
        }
    }

    /// Creates the directory (excluded from backup, protected) and refuses when the file on disk
    /// is a newer version than this build understands.
    private func prepareToWrite() -> Bool {
        if !versionChecked { checkVersionOnDisk() }
        guard !isReadOnly else { return false }
        ensureDirectory()
        return true
    }

    private func checkVersionOnDisk() {
        versionChecked = true
        guard let data = try? Data(contentsOf: url) else { return }
        let head = data.prefix(while: { $0 != 0x0A })
        let first = (try? JSONSerialization.jsonObject(with: head)) as? [String: Any]
        let whole = first ?? (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        if let version = Self.integer(whole?["version"]), version > Self.supportedVersion { isReadOnly = true }
    }

    private func ensureDirectory() {
        var directory = url.deletingLastPathComponent()
        let manager = FileManager.default
        guard !manager.fileExists(atPath: directory.path) else { return }
        try? manager.createDirectory(at: directory, withIntermediateDirectories: true,
                                     attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? directory.setResourceValues(values)
    }

    /// Renames an unparseable file out of the way, so the next write cannot destroy what was there.
    private func setAside<T>() -> DocumentRead<T> {
        moveAside()
        return .unreadable
    }

    private func setAside() -> LinesRead {
        moveAside()
        return .unreadable
    }

    private func moveAside() {
        let millis = Int64(clock().timeIntervalSince1970 * 1000)
        let aside = url.deletingLastPathComponent().appendingPathComponent("\(url.lastPathComponent).unreadable-\(millis)")
        try? FileManager.default.removeItem(at: aside)
        try? FileManager.default.moveItem(at: url, to: aside)
    }

    private struct Header: Encodable {
        let format: String
        var version = SpecFile.supportedVersion
    }

    /// `{format, version}` followed by the body's own keys, in one JSON object.
    private struct Envelope<Body: Encodable>: Encodable {
        let format: String
        let body: Body

        private enum Keys: String, CodingKey { case format, version }

        func encode(to encoder: Encoder) throws {
            var container = encoder.container(keyedBy: Keys.self)
            try container.encode(format, forKey: .format)
            try container.encode(SpecFile.supportedVersion, forKey: .version)
            try body.encode(to: encoder)
        }
    }
}
