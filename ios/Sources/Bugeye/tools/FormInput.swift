import Foundation

/// Form values as text: defaults, prefill, validation and the date formats.
enum FormInput {
    /// The device's zone, as the rest of Bugeye formats times in it.
    static var zone: TimeZone { NSTimeZone.default }

    static func defaults(_ fields: [FormField]) -> [String: String] {
        Dictionary(fields.map { ($0.key, $0.defaultValue) }, uniquingKeysWith: { first, _ in first })
    }

    /// Prefilled keys win over `values`. Unknown keys, and text a field can't hold, are ignored.
    static func prefilled(
        _ values: [String: String], with prefill: [String: String], fields: [FormField],
        timeZone: TimeZone = FormInput.zone
    ) -> [String: String] {
        var result = values
        for field in fields {
            guard let text = prefill[field.key], let accepted = accepted(text, for: field, timeZone: timeZone) else {
                continue
            }
            result[field.key] = accepted
        }
        return result
    }

    private static func accepted(_ text: String, for field: FormField, timeZone: TimeZone) -> String? {
        switch field.kind {
        case .text, .number: return text
        case .choice(let options): return options.contains(text) ? text : nil
        case .toggle: return text == "true" || text == "false" ? text : nil
        case .date:
            if text.isEmpty { return text }
            return date(fromDateText: text, timeZone: timeZone).map { dateText($0, timeZone: timeZone) }
        case .dateTime:
            if text.isEmpty { return text }
            return date(fromDateTimeText: text).map { dateTimeText($0, timeZone: timeZone) }
        }
    }

    /// Field key to its problem; empty when the form can be sent.
    static func problems(_ values: [String: String], fields: [FormField]) -> [String: String] {
        var problems: [String: String] = [:]
        for field in fields {
            let text = (values[field.key] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if field.required, text.isEmpty {
                problems[field.key] = "Required"
            } else if field.kind == .number, !text.isEmpty, !isNumber(text) {
                problems[field.key] = "Enter a number, such as -12 or 3.5"
            }
        }
        return problems
    }

    /// What `submit` gets: every key, with `""` for an empty optional field.
    static func submitted(_ values: [String: String], fields: [FormField]) -> [String: String] {
        var result: [String: String] = [:]
        for field in fields {
            let text = values[field.key] ?? ""
            result[field.key] = field.kind == .number ? text.trimmingCharacters(in: .whitespacesAndNewlines) : text
        }
        return result
    }

    /// `-12`, `3.5`: digits with an optional minus and fraction, nothing else.
    static func isNumber(_ text: String) -> Bool {
        var digits = Substring(text)
        if digits.first == "-" { digits = digits.dropFirst() }
        let parts = digits.split(separator: ".", maxSplits: 1, omittingEmptySubsequences: false)
        return parts.allSatisfy { !$0.isEmpty && $0.allSatisfy { ("0"..."9").contains($0) } }
    }

    static func numberText(_ value: Double) -> String {
        let formatter = NumberFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.numberStyle = .decimal
        formatter.usesGroupingSeparator = false
        formatter.maximumFractionDigits = 12
        return formatter.string(from: NSNumber(value: value)) ?? String(value)
    }

    // MARK: Dates

    static func dateText(_ date: Date, timeZone: TimeZone = FormInput.zone) -> String {
        dayFormatter(timeZone).string(from: date)
    }

    /// `2026-12-10T18:30:00+05:30`, in the device's offset for that date; UTC is `+00:00`, never `Z`.
    static func dateTimeText(_ date: Date, timeZone: TimeZone = FormInput.zone) -> String {
        posixFormatter(timeZone, "yyyy-MM-dd'T'HH:mm:ssxxx").string(from: date)
    }

    static func date(fromDateText text: String, timeZone: TimeZone = FormInput.zone) -> Date? {
        let formatter = dayFormatter(timeZone)
        guard let date = formatter.date(from: text), formatter.string(from: date) == text else { return nil }
        return date
    }

    static func date(fromDateTimeText text: String) -> Date? {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime]
        if let date = formatter.date(from: text) { return date }
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter.date(from: text)
    }

    private static func dayFormatter(_ timeZone: TimeZone) -> DateFormatter { posixFormatter(timeZone, "yyyy-MM-dd") }

    private static func posixFormatter(_ timeZone: TimeZone, _ format: String) -> DateFormatter {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = timeZone
        formatter.dateFormat = format
        return formatter
    }
}
