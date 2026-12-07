import SwiftUI
import UIKit

/// The "Find in body" capsule: the field, the "3 of 12" counter and the step buttons.
struct FindBar: View {
    @ObservedObject var find: BodyFind
    var placeholder = "Find in body"

    var body: some View {
        HStack(spacing: Space.s8) {
            Image(systemName: "magnifyingglass").font(.system(size: 16)).foregroundColor(BugeyeTheme.textTertiary)
                .accessibilityHidden(true)
            FindTextField(
                placeholder: placeholder, initial: find.typed, onChange: { find.type($0) },
                onReturn: { find.step(1) })
            if find.isActive {
                Text(find.counter)
                    .font(.bugeye(.supporting).monospacedDigit())
                    .foregroundColor(find.matches.isEmpty ? BugeyeTheme.warningText : BugeyeTheme.textSecondary)
                    .lineLimit(1)
                    .fixedSize()
                    .accessibilityIdentifier("bugeye.find.counter")
                stepButton("chevron.up", label: "Previous match", delta: -1)
                stepButton("chevron.down", label: "Next match", delta: 1)
            }
        }
        .padding(.leading, Space.s16).padding(.trailing, Space.s8).frame(minHeight: 44)
        .background(BugeyeTheme.surface, in: Capsule())
        .overlay(Capsule().stroke(BugeyeTheme.border, lineWidth: 1))
    }

    private func stepButton(_ symbol: String, label: String, delta: Int) -> some View {
        Button {
            find.step(delta)
        } label: {
            Image(systemName: symbol).font(.system(size: 15, weight: .semibold))
                .frame(width: 32, height: 36).contentShape(Rectangle())
        }
        .foregroundColor(BugeyeTheme.accentText)
        .disabled(find.matches.isEmpty)
        .accessibilityLabel(label)
    }
}

/// A text field that keeps the keyboard up when Return steps to the next match.
struct FindTextField: UIViewRepresentable {
    let placeholder: String
    var initial = ""
    let onChange: (String) -> Void
    let onReturn: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(parent: self) }

    func makeUIView(context: Context) -> UITextField {
        let field = UITextField()
        let font = UIFontMetrics(forTextStyle: TypeRole.search.uiStyle).scaledFont(
            for: UIFont(name: BugeyeFont.postScriptName(.regular), size: TypeRole.search.size)
                ?? .systemFont(ofSize: TypeRole.search.size))
        field.font = font
        field.adjustsFontForContentSizeCategory = true
        field.setContentHuggingPriority(.required, for: .vertical)
        field.text = initial
        field.textColor = UIColor(BugeyeTheme.textPrimary)
        field.tintColor = UIColor(BugeyeTheme.accentText)
        field.attributedPlaceholder = NSAttributedString(
            string: placeholder, attributes: [.foregroundColor: UIColor(BugeyeTheme.textTertiary), .font: font])
        field.autocapitalizationType = .none
        field.autocorrectionType = .no
        field.spellCheckingType = .no
        field.smartQuotesType = .no
        field.smartDashesType = .no
        field.returnKeyType = .next
        field.clearButtonMode = .whileEditing
        field.accessibilityIdentifier = "bugeye.find"
        field.delegate = context.coordinator
        field.addTarget(context.coordinator, action: #selector(Coordinator.changed(_:)), for: .editingChanged)
        field.setContentHuggingPriority(.defaultLow, for: .horizontal)
        field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return field
    }

    func updateUIView(_ field: UITextField, context: Context) {
        context.coordinator.parent = self
    }

    final class Coordinator: NSObject, UITextFieldDelegate {
        var parent: FindTextField

        init(parent: FindTextField) {
            self.parent = parent
        }

        @objc func changed(_ field: UITextField) {
            parent.onChange(field.text ?? "")
        }

        func textFieldShouldReturn(_ field: UITextField) -> Bool {
            parent.onReturn()
            return false
        }

        func textFieldShouldClear(_ field: UITextField) -> Bool {
            parent.onChange("")
            return true
        }
    }
}

extension TypeRole {
    var uiStyle: UIFont.TextStyle {
        switch style {
        case .title: return .title1
        case .title3: return .title3
        case .headline: return .headline
        case .subheadline: return .subheadline
        case .footnote: return .footnote
        default: return .caption2
        }
    }
}
