import SwiftUI

struct MethodBadge: View {
    let method: String

    var body: some View { Tag(text: method, kind: kind) }

    private var kind: Tag.Kind {
        switch method.uppercased() {
        case "GET": return .blue
        case "POST": return .purple
        case "PUT", "PATCH": return .yellow
        case "DELETE": return .accent
        default: return .outline
        }
    }
}

/// A line of text in a toned callout, for notices that need no title.
struct Banner: View {
    let text: String
    var tone = BugeyeTheme.Tone.amber

    var body: some View {
        Text(text).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textPrimary)
            .frame(maxWidth: .infinity, alignment: .leading).padding(14)
            .background(tone.fill, in: RoundedRectangle(cornerRadius: Radius.md, style: .continuous))
    }
}

/// Typed key and value rows in a card, the way properties are shown.
struct KeyValueList: View {
    let pairs: [(key: String, value: String)]

    var body: some View {
        InfoCard(rows: pairs.map { InfoItem(label: $0.key, value: $0.value, mono: true) })
    }
}

struct TypedValueList: View {
    let pairs: [(key: String, value: EventValue)]

    var body: some View {
        InfoCard(
            rows: pairs.map {
                InfoItem(label: $0.key, value: Self.shown($0.value), mono: true, json: $0.value.isContainer)
            })
    }

    /// Arrays and objects as the JSON view shows them, so a tap copies what is on screen.
    private static func shown(_ value: EventValue) -> String {
        guard value.isContainer else { return value.displayText }
        return JsonFormatter.formattedText(value.displayText) ?? value.displayText
    }
}
