import Compression
import Foundation

/// A minimal zip reader for tests: lists the central directory and extracts stored or deflated entries.
struct ZipReader {
    struct Entry {
        let name: String
        let method: UInt16
        let compressedSize: Int
        let size: Int
        let localHeaderOffset: Int
    }

    let data: Data
    let entries: [Entry]

    init(url: URL) throws {
        try self.init(data: Data(contentsOf: url))
    }

    init(data: Data) throws {
        self.data = data
        // The end-of-central-directory record is the last 22+ bytes, signature 0x06054b50.
        guard data.count >= 22,
              let eocd = (0...(data.count - 22)).reversed().first(where: { Self.u32(data, $0) == 0x0605_4b50 }) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        let count = Int(Self.u16(data, eocd + 10))
        var offset = Int(Self.u32(data, eocd + 16))
        var list: [Entry] = []
        for _ in 0..<count {
            guard Self.u32(data, offset) == 0x0201_4b50 else { throw CocoaError(.fileReadCorruptFile) }
            let nameLength = Int(Self.u16(data, offset + 28))
            let extraLength = Int(Self.u16(data, offset + 30))
            let commentLength = Int(Self.u16(data, offset + 32))
            let name = String(decoding: data[(offset + 46)..<(offset + 46 + nameLength)], as: UTF8.self)
            list.append(Entry(name: name, method: Self.u16(data, offset + 10),
                              compressedSize: Int(Self.u32(data, offset + 20)),
                              size: Int(Self.u32(data, offset + 24)),
                              localHeaderOffset: Int(Self.u32(data, offset + 42))))
            offset += 46 + nameLength + extraLength + commentLength
        }
        entries = list
    }

    var names: [String] { entries.map(\.name) }

    func contents(of name: String) throws -> Data {
        guard let entry = entries.first(where: { $0.name == name }) else { throw CocoaError(.fileNoSuchFile) }
        let header = entry.localHeaderOffset
        let start = header + 30 + Int(Self.u16(data, header + 26)) + Int(Self.u16(data, header + 28))
        let raw = data[start..<(start + entry.compressedSize)]
        if entry.method == 0 { return Data(raw) }
        guard entry.method == 8 else { throw CocoaError(.fileReadUnsupportedScheme) }
        var output = Data(count: entry.size)
        let written = output.withUnsafeMutableBytes { out in
            raw.withUnsafeBytes { input in
                compression_decode_buffer(out.bindMemory(to: UInt8.self).baseAddress!, entry.size,
                                          input.bindMemory(to: UInt8.self).baseAddress!, entry.compressedSize,
                                          nil, COMPRESSION_ZLIB)
            }
        }
        guard written == entry.size else { throw CocoaError(.fileReadCorruptFile) }
        return output
    }

    private static func u16(_ data: Data, _ offset: Int) -> UInt16 {
        UInt16(data[data.startIndex + offset]) | UInt16(data[data.startIndex + offset + 1]) << 8
    }

    private static func u32(_ data: Data, _ offset: Int) -> UInt32 {
        UInt32(u16(data, offset)) | UInt32(u16(data, offset + 2)) << 16
    }
}
