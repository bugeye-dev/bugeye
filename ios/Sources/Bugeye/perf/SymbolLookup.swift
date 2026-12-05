import Foundation
import Darwin

@_silgen_name("swift_demangle")
private func bugeyeSwiftDemangle(_ mangledName: UnsafePointer<CChar>?,
                                   _ mangledNameLength: UInt,
                                   _ outputBuffer: UnsafeMutablePointer<CChar>?,
                                   _ outputBufferSize: UnsafeMutablePointer<UInt>?,
                                   _ flags: UInt32) -> UnsafeMutablePointer<CChar>?

/// libc++abi's demangler, for the C++ frames of SwiftUI's AttributeGraph and friends.
@_silgen_name("__cxa_demangle")
private func bugeyeCxxDemangle(_ mangledName: UnsafePointer<CChar>?,
                                 _ outputBuffer: UnsafeMutablePointer<CChar>?,
                                 _ length: UnsafeMutablePointer<Int>?,
                                 _ status: UnsafeMutablePointer<Int32>?) -> UnsafeMutablePointer<CChar>?

extension MachStats {
    /// Looks up each address after the thread has been resumed (dladdr takes dyld's lock).
    static func symbolicate(_ addresses: [UInt]) -> [StackFrame] {
        addresses.enumerated().map { index, address in
            // A return address points just past the call; step back into the calling instruction.
            let lookup = index == 0 ? address : address &- 1
            var info = Dl_info()
            guard dladdr(UnsafeRawPointer(bitPattern: lookup), &info) != 0 else {
                // Code no binary claims — e.g. the hook Xcode installs to mirror os_log to its console.
                return StackFrame(index: index, address: address, image: "unregistered code", symbol: nil,
                                          symbolOffset: 0, imageOffset: address, isAppCode: false)
            }
            let imagePath = info.dli_fname.map { String(cString: $0) } ?? ""
            let image = imagePath.isEmpty ? "???" : (imagePath as NSString).lastPathComponent
            let base = UInt(bitPattern: info.dli_fbase)
            let symbol = info.dli_sname.map { demangle(String(cString: $0)) }
            let start = UInt(bitPattern: info.dli_saddr)
            return StackFrame(index: index, address: address, image: image, symbol: symbol,
                                      symbolOffset: start > 0 && lookup >= start ? lookup - start : 0,
                                      imageOffset: address &- base, isAppCode: Self.isAppImage(path: imagePath))
        }
    }

    /// True for code that ships inside the app bundle (its executable, debug dylib and embedded
    /// frameworks) or in a test bundle, as opposed to system libraries.
    private static func isAppImage(path: String) -> Bool {
        guard !path.isEmpty else { return false }
        return path.hasPrefix(Bundle.main.bundlePath) || path.contains(".xctest/")
    }

    /// Swift `$s5MyApp…` → `MyApp.Model.load() -> ()`, and C++
    /// `_ZN2AG5Graph…` → `AG::Graph::…`; anything else unchanged.
    static func demangle(_ symbol: String) -> String {
        if symbol.hasPrefix("$s") || symbol.hasPrefix("_$s") || symbol.hasPrefix("$S") {
            return symbol.withCString { pointer -> String in
                guard let demangled = bugeyeSwiftDemangle(pointer, UInt(strlen(pointer)), nil, nil, 0) else { return symbol }
                defer { free(demangled) }
                return String(cString: demangled)
            }
        }
        if symbol.hasPrefix("_Z") {
            return symbol.withCString { pointer -> String in
                var status: Int32 = 0
                guard let demangled = bugeyeCxxDemangle(pointer, nil, nil, &status), status == 0 else { return symbol }
                defer { free(demangled) }
                return String(cString: demangled)
            }
        }
        return symbol
    }
}
