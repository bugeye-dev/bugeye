import Foundation

/// The file operations `SpecFile` writes with. Injectable so a test can see that every write goes
/// through a temp file and a rename.
struct SpecFileSystem {
    /// Writes `data` to a new file at the URL (the temp file).
    var writeTemp: (Data, URL) throws -> Void
    /// Atomically replaces the second URL with the first.
    var replace: (URL, URL) throws -> Void
    /// Reads the whole file. Tests throw from here to simulate a file that exists but cannot be read.
    var read: (URL) throws -> Data = { try Data(contentsOf: $0) }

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

/// Why a store may not write its file for the rest of this run (spec reader rules 1, 5 and 6).
enum ReadOnlyReason: Equatable {
    /// The file's `version` is newer than this build supports.
    case newerVersion
    /// The file exists but could not be read (protected data not available yet, permissions, I/O error).
    case unreadable
    /// The file holds content this build does not understand (an unknown key, enum value or type).
    case notUnderstood
    /// The last write failed (disk full, no permission, I/O error). Unlike the others it never
    /// blocks writes: the next one may succeed, and the notice goes away when it does.
    case saveFailed

    /// The one-line notice shown where the store's data is shown.
    var notice: String {
        switch self {
        case .saveFailed: return "Changes could not be saved."
        case .newerVersion, .notUnderstood: return "Saved with a newer Bugeye. Changes are not saved."
        case .unreadable: return "Could not read saved data. Changes are not saved."
        }
    }
}

/// One spec data file: reads and writes by the rules in `spec/README.md`.
///
/// - A `version` newer than supported is read-only: nothing loads and the file is never overwritten.
/// - A read that fails for any reason except "no such file", and a document with content this build
///   does not understand, are read-only for the run too (`readOnlyReason`).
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
    /// Set once the file turns out to be newer, unreadable or (documents only) not understood; every
    /// write, rewrite and removal is refused from then on. A JSON Lines file is never `.notUnderstood`:
    /// it keeps the raw bytes of every line, so appending and trimming lose nothing.
    private(set) var readOnlyReason: ReadOnlyReason?
    var isReadOnly: Bool { readOnlyReason != nil }
    /// True from a write that failed until the next one that succeeds. A write refused because the
    /// file is read-only does not count: `readOnlyReason` already says so.
    private(set) var lastWriteFailed = false {
        didSet { if lastWriteFailed != oldValue { onNoticeChange?() } }
    }
    /// What a store shows above its data: why it is read-only, else that the last save failed.
    var noticeReason: ReadOnlyReason? { readOnlyReason ?? (lastWriteFailed ? .saveFailed : nil) }
    /// Called, on the writing thread, when `noticeReason` may have changed because a write failed
    /// or succeeded.
    var onNoticeChange: (() -> Void)?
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
    /// A body that reports `ReportsUnderstanding` and does not understand everything is still returned,
    /// and the file becomes read-only for this run.
    func readDocument<Body: Decodable>(_ type: Body.Type) -> DocumentRead<Body> {
        guard let data = beginRead() else { return readFailed() ? .unreadable : .missing }
        guard let object = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              object["format"] as? String == format,
              let version = Self.integer(object["version"]), version >= 1 else {
            return setAside()
        }
        if version > Self.supportedVersion {
            readOnlyReason = .newerVersion
            return .newerVersion
        }
        guard let body = try? SpecJSON.makeDecoder().decode(Body.self, from: data) else { return setAside() }
        if let report = body as? ReportsUnderstanding, !report.isFullyUnderstood { readOnlyReason = .notUnderstood }
        return .loaded(body)
    }

    /// Writes `{format, version, ...body}`. Returns false when refused (newer file) or on failure.
    @discardableResult
    func writeDocument<Body: Encodable>(_ body: Body) -> Bool {
        guard let data = try? SpecJSON.makeEncoder().encode(Envelope(format: format, body: body)) else {
            lastWriteFailed = true
            return false
        }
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
        guard let data = beginRead() else { return readFailed() ? .unreadable : .missing }
        var lines = data.split(separator: 0x0A, omittingEmptySubsequences: true).map { Data($0) }
        guard !lines.isEmpty,
              let header = (try? JSONSerialization.jsonObject(with: lines.removeFirst())) as? [String: Any],
              header["format"] as? String == format,
              let version = Self.integer(header["version"]), version >= 1 else {
            return setAside()
        }
        if version > Self.supportedVersion {
            readOnlyReason = .newerVersion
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
            lastWriteFailed = false
            return true
        } catch {
            lastWriteFailed = true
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
    ///
    /// No `F_FULLFSYNC` before the rename: a process crash cannot lose the data (the kernel has it),
    /// but a power cut right after the rename could, on some file systems, keep the rename and lose
    /// the data. That is acceptable for a debugging tool and avoids a full cache flush per write.
    private func replaceContents(with data: Data) -> Bool {
        Self.accessObserver?(url)
        guard prepareToWrite() else { return false }
        let temp = url.deletingLastPathComponent()
            .appendingPathComponent(".\(url.lastPathComponent).tmp-\(UUID().uuidString)")
        do {
            try fileSystem.writeTemp(data, temp)
            try fileSystem.replace(temp, url)
            lastWriteFailed = false
            return true
        } catch {
            try? FileManager.default.removeItem(at: temp)
            lastWriteFailed = true
            return false
        }
    }

    /// Creates the directory (excluded from backup, protected) and refuses when the file on disk
    /// is a newer version than this build understands, or could not be read.
    private func prepareToWrite() -> Bool {
        if !versionChecked { checkVersionOnDisk() }
        guard readOnlyReason == nil else { return false }
        ensureDirectory()
        return true
    }

    private func checkVersionOnDisk() {
        versionChecked = true
        let data: Data
        do {
            data = try fileSystem.read(url)
        } catch {
            if !Self.isNoSuchFile(error) { readOnlyReason = .unreadable }
            return
        }
        let head = data.prefix(while: { $0 != 0x0A })
        let first = (try? JSONSerialization.jsonObject(with: head)) as? [String: Any]
        let whole = first ?? (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        if let version = Self.integer(whole?["version"]), version > Self.supportedVersion { readOnlyReason = .newerVersion }
    }

    // MARK: - Reading

    private var lastReadFailed = false

    /// Starts a read: the access is reported, housekeeping runs, and an earlier "unreadable" verdict is
    /// forgotten so a retry can succeed. Returns nil when there is nothing to read (see `readFailed`).
    private func beginRead() -> Data? {
        Self.accessObserver?(url)
        if readOnlyReason == .unreadable { readOnlyReason = nil }
        lastReadFailed = false
        housekeeping()
        do {
            let data = try fileSystem.read(url)
            versionChecked = true
            return data
        } catch {
            if !Self.isNoSuchFile(error) {
                lastReadFailed = true
                readOnlyReason = .unreadable
            }
            return nil
        }
    }

    private func readFailed() -> Bool { lastReadFailed }

    /// "No such file" is the only read error that means an empty store; every other error means
    /// "we do not know what is there".
    static func isNoSuchFile(_ error: Error) -> Bool {
        let nsError = error as NSError
        if nsError.domain == NSCocoaErrorDomain, nsError.code == CocoaError.fileReadNoSuchFile.rawValue
            || nsError.code == CocoaError.fileNoSuchFile.rawValue { return true }
        if nsError.domain == NSPOSIXErrorDomain, nsError.code == Int(ENOENT) || nsError.code == Int(ENOTDIR) { return true }
        if let underlying = nsError.userInfo[NSUnderlyingErrorKey] as? Error { return isNoSuchFile(underlying) }
        return false
    }

    /// Run at every load: delete temp files left by a crash between write and rename (older than a
    /// day), keep only the newest 3 `.unreadable-*` copies, and make sure the directory is still
    /// excluded from backup (an earlier attempt may have failed).
    private func housekeeping() {
        let directory = url.deletingLastPathComponent()
        let manager = FileManager.default
        guard let names = try? manager.contentsOfDirectory(atPath: directory.path) else { return }
        let now = clock()
        let tempPrefix = ".\(url.lastPathComponent).tmp-"
        let asidePrefix = "\(url.lastPathComponent).unreadable-"
        var aside: [(stamp: Int64, name: String)] = []
        for name in names {
            if name.hasPrefix(tempPrefix) {
                let path = directory.appendingPathComponent(name).path
                let modified = (try? manager.attributesOfItem(atPath: path)[.modificationDate]) as? Date
                if let modified, now.timeIntervalSince(modified) > 86_400 { try? manager.removeItem(atPath: path) }
            } else if name.hasPrefix(asidePrefix) {
                aside.append((Int64(name.dropFirst(asidePrefix.count)) ?? 0, name))
            }
        }
        for old in aside.sorted(by: { $0.stamp > $1.stamp }).dropFirst(Self.keptUnreadableCopies) {
            try? manager.removeItem(at: directory.appendingPathComponent(old.name))
        }
        excludeFromBackup(directory)
    }

    static let keptUnreadableCopies = 3

    private func excludeFromBackup(_ directory: URL) {
        var directory = directory
        if (try? directory.resourceValues(forKeys: [.isExcludedFromBackupKey]))?.isExcludedFromBackup == true { return }
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? directory.setResourceValues(values)
    }

    private func ensureDirectory() {
        let directory = url.deletingLastPathComponent()
        let manager = FileManager.default
        guard !manager.fileExists(atPath: directory.path) else { return excludeFromBackup(directory) }
        try? manager.createDirectory(at: directory, withIntermediateDirectories: true,
                                     attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
        excludeFromBackup(directory)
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
