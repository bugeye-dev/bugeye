import Foundation

/// Turns a demangled Swift symbol into a readable `Type.method`.
enum FrameName {
    private static let accessors: Set<String> = [
        "getter", "setter", "modify", "read", "_modify", "_read", "unsafeAddressor", "unsafeMutableAddressor",
        "__ivar_destroyer"
    ]
    private static let noise = ["specialized ", "partial apply for ", "merged ", "@objc ", "static ", "dynamic "]

    /// `module` is dropped from a two-part name, so a top-level function reads as its own name.
    static func readable(_ symbol: String, module: String? = nil) -> String {
        var text = symbol
        if let witness = witnessName(text) { return witness }
        stripPrefixes(&text)
        let head = headOfName(text)
        var parts = head.split(separator: ".").map(String.init).filter { !$0.isEmpty && !accessors.contains($0) }
        parts = parts.map {
            switch $0 {
            case "__allocating_init": return "init"
            case "__deallocating_deinit": return "deinit"
            default: return $0
            }
        }
        guard !parts.isEmpty else { return symbol }
        if parts.count == 2, let module, normalized(parts[0]) == normalized(module) { parts.removeFirst() }
        if parts.count > 2 { parts = Array(parts.suffix(2)) }
        return parts.joined(separator: ".")
    }

    /// The module a demangled Swift symbol belongs to, such as `MyApp`.
    static func module(of symbol: String) -> String? {
        if symbol.hasPrefix("protocol witness for "), let range = symbol.range(of: " in ", options: .backwards) {
            return String(symbol[range.upperBound...])
        }
        var text = symbol
        if let module = stripPrefixes(&text) { return module }
        let head = headOfName(text)
        guard head.contains("."), let first = head.split(separator: ".").first else { return nil }
        return String(first)
    }

    private static func normalized(_ name: String) -> String {
        name.replacingOccurrences(of: "-", with: "_").replacingOccurrences(of: " ", with: "_")
    }

    /// `protocol witness for SwiftUI.View.body.getter in conformance MyApp.Home : SwiftUI.View in MyApp`
    private static func witnessName(_ text: String) -> String? {
        let lead = "protocol witness for "
        guard text.hasPrefix(lead), let range = text.range(of: " in conformance ") else { return nil }
        let member = readable(String(text[text.index(text.startIndex, offsetBy: lead.count)..<range.lowerBound]))
        var conformer = String(text[range.upperBound...])
        if let end = conformer.range(of: " : ") { conformer = String(conformer[..<end.lowerBound]) }
        let type = readable(conformer)
        let name = member.split(separator: ".").last.map(String.init) ?? member
        return "\(type.split(separator: ".").last.map(String.init) ?? type).\(name)"
    }

    /// Removes `closure #1 (..) in `, `implicit closure #2 in `, `inner #1 in ` and the specialization words.
    /// Returns the module of an `(extension in Module):` it removed.
    @discardableResult
    private static func stripPrefixes(_ text: inout String) -> String? {
        var extensionModule: String?
        var changed = true
        while changed {
            changed = false
            for word in noise where text.hasPrefix(word) {
                text.removeFirst(word.count)
                changed = true
            }
            if text.hasPrefix("generic specialization "), let range = text.range(of: " of ") {
                text = String(text[range.upperBound...])
                changed = true
            }
            if text.hasPrefix("(extension in "), let close = text.range(of: "):") {
                extensionModule = String(text[text.index(text.startIndex, offsetBy: 14)..<close.lowerBound])
                text = String(text[close.upperBound...])
                changed = true
            }
            if let local = localNameEnd(text) {
                text = String(text[local...])
                changed = true
            }
        }
        return extensionModule
    }

    /// For `name #N ... in Outer`, where `name` is a closure or local function, the index after ` in `.
    private static func localNameEnd(_ text: String) -> String.Index? {
        guard let hash = text.range(of: " #"), hash.upperBound < text.endIndex,
            text[hash.upperBound].isNumber, !text[..<hash.lowerBound].contains("(")
        else { return nil }
        var depth = 0
        var index = hash.upperBound
        while index < text.endIndex {
            let character = text[index]
            let next = text.index(after: index)
            if character == "-", next < text.endIndex, text[next] == ">" {
                index = text.index(after: next)
                continue
            }
            if character == "(" || character == "<" { depth += 1 }
            if character == ")" || character == ">" { depth -= 1 }
            if depth == 0, text[index...].hasPrefix(" in ") { return text.index(index, offsetBy: 4) }
            index = next
        }
        return nil
    }

    /// The dotted name before the argument list, return type or property type, without generic arguments.
    private static func headOfName(_ text: String) -> String {
        var result = ""
        var depth = 0
        var index = text.startIndex
        while index < text.endIndex {
            let character = text[index]
            if depth == 0 {
                if character == "(" { break }
                if text[index...].hasPrefix(" : ") || text[index...].hasPrefix(" -> ") { break }
            }
            if character == "<" {
                depth += 1
            } else if character == ">" {
                depth = max(0, depth - 1)
            } else if depth == 0 {
                result.append(character)
            }
            index = text.index(after: index)
        }
        // "outlined copy of MyApp.Foo": keep the last word.
        return result.split(separator: " ").last.map(String.init) ?? result
    }
}

extension StackFrame {
    /// `Type.method`, for list rows and titles. The full symbol stays in the stack.
    var readableName: String? {
        guard let symbol else { return nil }
        let module = image.hasSuffix(".debug.dylib") ? String(image.dropLast(".debug.dylib".count)) : image
        return FrameName.readable(symbol, module: module)
    }
}
