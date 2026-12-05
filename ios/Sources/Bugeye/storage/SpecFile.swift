import Foundation

/// Injectable so a test can see that every write goes through a temp file and a rename.
struct SpecFileSystem {
    var writeTemp: (Data, URL) throws -> Void
    var replace: (URL, URL) throws -> Void
    /// Tests throw from here to simulate a file that exists but can't be read.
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

/// Spec reader rules 1, 5 and 6.
enum ReadOnlyReason: Equatable {
    case newerVersion
    case unreadable
    case notUnderstood
    /// Never blocks writes: the next one may succeed and clear the notice.
    case saveFailed

    var notice: String {
        switch self {
        case .saveFailed: return "Changes could not be saved."
        case .newerVersion, .notUnderstood: return "Saved with a newer Bugeye. Changes are not saved."
        case .unreadable: return "Could not read saved data. Changes are not saved."
        }
    }
}

/// Reads and writes by the rules in `spec/README.md`. Not thread-safe: use it from `BugeyeStorage.ioQueue`.
final class SpecFile {
    enum DocumentRead<Body> {
        case missing
        case newerVersion
        case unreadable
        case loaded(Body)
    }

    enum LinesRead {
        case missing
        case newerVersion
        case unreadable
        case loaded(lines: [Data])
    }

    static let supportedVersion = 1

    /// Tests use it to assert that no disk access happens on the main thread.
    static var accessObserver: ((URL) -> Void)?

    let url: URL
    let format: String
    private let fileSystem: SpecFileSystem
    private let clock: () -> Date
    /// Once set, every write, rewrite and removal is refused. A JSON Lines file is never `.notUnderstood`: it keeps every line's raw bytes.
    private(set) var readOnlyReason: ReadOnlyReason?
    var isReadOnly: Bool { readOnlyReason != nil }
    /// A write refused on a read-only file doesn't count; `readOnlyReason` already says so.
    private(set) var lastWriteFailed = false {
        didSet { if lastWriteFailed != oldValue { onNoticeChange?() } }
    }
    var noticeReason: ReadOnlyReason? { readOnlyReason ?? (lastWriteFailed ? .saveFailed : nil) }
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

    /// A body that doesn't fully understand its content is still returned, and the file turns read-only for the run.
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

    @discardableResult
    func writeDocument<Body: Encodable>(_ body: Body) -> Bool {
        guard let data = try? SpecJSON.makeEncoder().encode(Envelope(format: format, body: body)) else {
            lastWriteFailed = true
            return false
        }
        return replaceContents(with: data)
    }

    static func encodeDocument<Body: Encodable>(format: String, body: Body) -> Data? {
        try? SpecJSON.makeEncoder().encode(Envelope(format: format, body: body))
    }

    static func encodeLines(format: String, lines: [Data]) -> Data {
        let header = (try? SpecJSON.makeEncoder().encode(Header(format: format))) ?? Data()
        return joined(header: header, lines: lines)
    }

    // MARK: - JSON Lines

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

    @discardableResult
    func rewrite(lines: [Data]) -> Bool {
        replaceContents(with: Self.joined(header: headerLine, lines: lines))
    }

    /// A torn last line from a crash is ended first, so the new record starts on its own line.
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

    // No F_FULLFSYNC: a process crash can't lose the data, and a power cut after the rename is acceptable for a debugging tool.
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

    /// Forgets an earlier unreadable verdict so a retry can succeed.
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

    /// Only "no such file" means empty; any other read error means we don't know what's there.
    static func isNoSuchFile(_ error: Error) -> Bool {
        let nsError = error as NSError
        if nsError.domain == NSCocoaErrorDomain, nsError.code == CocoaError.fileReadNoSuchFile.rawValue
            || nsError.code == CocoaError.fileNoSuchFile.rawValue { return true }
        if nsError.domain == NSPOSIXErrorDomain, nsError.code == Int(ENOENT) || nsError.code == Int(ENOTDIR) { return true }
        if let underlying = nsError.userInfo[NSUnderlyingErrorKey] as? Error { return isNoSuchFile(underlying) }
        return false
    }

    /// Run at every load: delete temp files older than a day left by a crash, keep the newest 3 `.unreadable-*` copies, retry the backup exclusion.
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

    /// So the next write can't destroy what was there.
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
