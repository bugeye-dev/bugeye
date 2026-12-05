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

    static func data(for entries: [Entry], modified: Date) throws -> Data {
        let (dosTime, dosDate) = dosStamp(modified)
        var archive = Data()
        var directory = Data()
        for entry in entries {
            let name = Data(entry.name.utf8)
            let size = entry.data.count
            guard size < Int(UInt32.max), name.count < Int(UInt16.max), archive.count < Int(UInt32.max) else {
                throw Failure.tooLarge
            }
            let checksum = crc32(entry.data)
            let offset = UInt32(archive.count)

            archive.append(le32(0x0403_4b50))           // local file header
            archive.append(le16(20))                    // version needed
            archive.append(le16(0x0800))                // flags: UTF-8 names
            archive.append(le16(0))                     // method: stored
            archive.append(le16(dosTime))
            archive.append(le16(dosDate))
            archive.append(le32(checksum))
            archive.append(le32(UInt32(size)))          // compressed size
            archive.append(le32(UInt32(size)))          // uncompressed size
            archive.append(le16(UInt16(name.count)))
            archive.append(le16(0))                     // extra length
            archive.append(name)
            archive.append(entry.data)

            directory.append(le32(0x0201_4b50))         // central directory header
            directory.append(le16(20))                  // version made by
            directory.append(le16(20))                  // version needed
            directory.append(le16(0x0800))
            directory.append(le16(0))
            directory.append(le16(dosTime))
            directory.append(le16(dosDate))
            directory.append(le32(checksum))
            directory.append(le32(UInt32(size)))
            directory.append(le32(UInt32(size)))
            directory.append(le16(UInt16(name.count)))
            directory.append(le16(0))                   // extra length
            directory.append(le16(0))                   // comment length
            directory.append(le16(0))                   // disk number
            directory.append(le16(0))                   // internal attributes
            directory.append(le32(0))                   // external attributes
            directory.append(le32(offset))
            directory.append(name)
        }
        guard entries.count < Int(UInt16.max), archive.count + directory.count < Int(UInt32.max) else {
            throw Failure.tooLarge
        }
        let directoryOffset = UInt32(archive.count)
        archive.append(directory)
        archive.append(le32(0x0605_4b50))               // end of central directory
        archive.append(le16(0))
        archive.append(le16(0))
        archive.append(le16(UInt16(entries.count)))
        archive.append(le16(UInt16(entries.count)))
        archive.append(le32(UInt32(directory.count)))
        archive.append(le32(directoryOffset))
        archive.append(le16(0))                         // comment length
        return archive
    }

    // MARK: - CRC-32 (IEEE 802.3, the zip checksum)

    private static let table: [UInt32] = (0..<256).map { index -> UInt32 in
        var value = UInt32(index)
        for _ in 0..<8 { value = value & 1 == 1 ? 0xEDB8_8320 ^ (value >> 1) : value >> 1 }
        return value
    }

    static func crc32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in data { crc = table[Int((crc ^ UInt32(byte)) & 0xFF)] ^ (crc >> 8) }
        return ~crc
    }

    // MARK: - Encoding

    private static func le16(_ value: UInt16) -> Data { Data([UInt8(value & 0xFF), UInt8(value >> 8)]) }

    private static func le32(_ value: UInt32) -> Data {
        Data([UInt8(value & 0xFF), UInt8((value >> 8) & 0xFF), UInt8((value >> 16) & 0xFF), UInt8(value >> 24)])
    }

    /// MS-DOS time and date, in the local time zone, years 1980 to 2107.
    private static func dosStamp(_ date: Date) -> (time: UInt16, date: UInt16) {
        let parts = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day, .hour, .minute, .second], from: date)
        let year = min(max((parts.year ?? 1980) - 1980, 0), 127)
        let time = ((parts.hour ?? 0) << 11) | ((parts.minute ?? 0) << 5) | ((parts.second ?? 0) / 2)
        let day = (year << 9) | ((parts.month ?? 1) << 5) | (parts.day ?? 1)
        return (UInt16(time), UInt16(day))
    }
}
