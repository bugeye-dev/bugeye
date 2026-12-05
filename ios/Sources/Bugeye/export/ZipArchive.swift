import Foundation

/// Writes a zip with every entry STORED (not compressed), so the format fits in one small type.
///
/// Why not `NSFileCoordinator` with `.forUploading`: it puts every file under a folder named
/// after the staging directory, so `manifest.json` would not be at the root of the bundle.
enum ZipArchive {
    struct Entry {
        let name: String
        let data: Data
    }

    enum Failure: Error {
        /// An entry or the archive is too large for the plain (non-zip64) format.
        case tooLarge
    }

    /// Writes `entries`, in the order given, to `destination`.
    static func write(_ entries: [Entry], modified: Date, to destination: URL) throws {
        try data(for: entries, modified: modified).write(to: destination, options: .atomic)
    }

    /// The whole archive in memory. Exports stream through ``Writer`` instead; this is for small
    /// archives and tests, and goes through the same writer.
    static func data(for entries: [Entry], modified: Date) throws -> Data {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("bugeye-zip-\(UUID().uuidString)")
        guard FileManager.default.createFile(atPath: url.path, contents: nil) else { throw CocoaError(.fileWriteUnknown) }
        defer { try? FileManager.default.removeItem(at: url) }
        let handle = try FileHandle(forWritingTo: url)
        do {
            let writer = Writer(handle: handle, modified: modified)
            for entry in entries { try writer.addEntry(name: entry.name, data: entry.data) }
            try writer.finish()
            try handle.close()
        } catch {
            try? handle.close()
            throw error
        }
        return try Data(contentsOf: url)
    }

    /// Writes a zip to a file entry by entry. An entry's bytes go to disk as they are produced; its
    /// local header is written first with a zero checksum and size, then patched in place once the
    /// bytes are known. Only the central directory (a few dozen bytes per entry) is kept in memory.
    final class Writer {
        private let handle: FileHandle
        private let dosTime: UInt16
        private let dosDate: UInt16
        private var offset: UInt64 = 0
        private var directory = Data()
        private var count = 0

        /// Writes from the start of `handle`, which must be empty and positioned at 0.
        init(handle: FileHandle, modified: Date) {
            self.handle = handle
            (dosTime, dosDate) = ZipArchive.dosStamp(modified)
        }

        func addEntry(name: String, data: Data) throws {
            try addEntry(name: name) { sink in try sink(data) }
        }

        /// Adds an entry whose bytes `body` hands to the `sink` it is given, in as many pieces as it likes.
        func addEntry(name: String, body: (_ sink: (Data) throws -> Void) throws -> Void) throws {
            let nameBytes = Data(name.utf8)
            guard nameBytes.count < Int(UInt16.max), count < Int(UInt16.max) - 1, offset < UInt64(UInt32.max) else {
                throw Failure.tooLarge
            }
            let headerOffset = UInt32(offset)
            var header = Data()
            header.append(le32(0x0403_4b50))            // local file header
            header.append(le16(20))                     // version needed
            header.append(le16(0x0800))                 // flags: UTF-8 names
            header.append(le16(0))                      // method: stored
            header.append(le16(dosTime))
            header.append(le16(dosDate))
            header.append(le32(0))                      // checksum, patched below
            header.append(le32(0))                      // compressed size, patched below
            header.append(le32(0))                      // uncompressed size, patched below
            header.append(le16(UInt16(nameBytes.count)))
            header.append(le16(0))                      // extra length
            header.append(nameBytes)
            try put(header)

            var crc: UInt32 = 0
            var size: UInt64 = 0
            try body { piece in
                size += UInt64(piece.count)
                guard size < UInt64(UInt32.max), offset + UInt64(piece.count) < UInt64(UInt32.max) else { throw Failure.tooLarge }
                crc = ZipArchive.crc32(piece, continuing: crc)
                try put(piece)
            }

            // Patch checksum and sizes, which sit 14 bytes into the header, then return to the end.
            let end = offset
            try handle.seek(toOffset: UInt64(headerOffset) + 14)
            try handle.write(contentsOf: le32(crc) + le32(UInt32(size)) + le32(UInt32(size)))
            try handle.seek(toOffset: end)

            directory.append(le32(0x0201_4b50))         // central directory header
            directory.append(le16(20))                  // version made by
            directory.append(le16(20))                  // version needed
            directory.append(le16(0x0800))
            directory.append(le16(0))
            directory.append(le16(dosTime))
            directory.append(le16(dosDate))
            directory.append(le32(crc))
            directory.append(le32(UInt32(size)))
            directory.append(le32(UInt32(size)))
            directory.append(le16(UInt16(nameBytes.count)))
            directory.append(le16(0))                   // extra length
            directory.append(le16(0))                   // comment length
            directory.append(le16(0))                   // disk number
            directory.append(le16(0))                   // internal attributes
            directory.append(le32(0))                   // external attributes
            directory.append(le32(headerOffset))
            directory.append(nameBytes)
            count += 1
        }

        /// Writes the central directory and the end record. Call once, after the last entry.
        func finish() throws {
            guard offset + UInt64(directory.count) + 22 < UInt64(UInt32.max) else { throw Failure.tooLarge }
            var tail = directory
            tail.append(le32(0x0605_4b50))              // end of central directory
            tail.append(le16(0))
            tail.append(le16(0))
            tail.append(le16(UInt16(count)))
            tail.append(le16(UInt16(count)))
            tail.append(le32(UInt32(directory.count)))
            tail.append(le32(UInt32(offset)))
            tail.append(le16(0))                        // comment length
            try put(tail)
        }

        private func le16(_ value: UInt16) -> Data { ZipArchive.le16(value) }
        private func le32(_ value: UInt32) -> Data { ZipArchive.le32(value) }

        private func put(_ data: Data) throws {
            try handle.write(contentsOf: data)
            offset += UInt64(data.count)
        }
    }

    // MARK: - CRC-32 (IEEE 802.3, the zip checksum)

    private static let table: [UInt32] = (0..<256).map { index -> UInt32 in
        var value = UInt32(index)
        for _ in 0..<8 { value = value & 1 == 1 ? 0xEDB8_8320 ^ (value >> 1) : value >> 1 }
        return value
    }

    /// The CRC-32 of `data`; pass the result for the earlier pieces as `continuing` to checksum a stream.
    static func crc32(_ data: Data, continuing previous: UInt32 = 0) -> UInt32 {
        var crc = ~previous
        table.withUnsafeBufferPointer { table in
            data.withUnsafeBytes { (bytes: UnsafeRawBufferPointer) in
                for byte in bytes { crc = table[Int((crc ^ UInt32(byte)) & 0xFF)] ^ (crc >> 8) }
            }
        }
        return ~crc
    }

    // MARK: - Encoding

    fileprivate static func le16(_ value: UInt16) -> Data { Data([UInt8(value & 0xFF), UInt8(value >> 8)]) }

    fileprivate static func le32(_ value: UInt32) -> Data {
        Data([UInt8(value & 0xFF), UInt8((value >> 8) & 0xFF), UInt8((value >> 16) & 0xFF), UInt8(value >> 24)])
    }

    /// MS-DOS time and date, in the local time zone, years 1980 to 2107.
    fileprivate static func dosStamp(_ date: Date) -> (time: UInt16, date: UInt16) {
        let parts = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day, .hour, .minute, .second], from: date)
        let year = min(max((parts.year ?? 1980) - 1980, 0), 127)
        let time = ((parts.hour ?? 0) << 11) | ((parts.minute ?? 0) << 5) | ((parts.second ?? 0) / 2)
        let day = (year << 9) | ((parts.month ?? 1) << 5) | (parts.day ?? 1)
        return (UInt16(time), UInt16(day))
    }
}
