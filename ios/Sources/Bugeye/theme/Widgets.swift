import SwiftUI
import UIKit

struct MethodBadge: View {
    let method: String

    var body: some View {
        Text(method)
            .font(.caption2.weight(.bold))
            .foregroundColor(BugeyeTheme.textPrimary)
            .padding(.horizontal, 6)
            .padding(.vertical, 3)
            .background(BugeyeTheme.surfaceRaised)
            .cornerRadius(4)
            .lineLimit(1)
            .fixedSize()
            .frame(minWidth: 52)
    }
}

struct EmptyState: View {
    let systemImage: String
    let title: String
    let message: String

    var body: some View {
        VStack(spacing: 8) {
            Spacer()
            Image(systemName: systemImage)
                .font(.largeTitle)
                .foregroundColor(BugeyeTheme.textSecondary)
            Text(title)
                .font(.subheadline.weight(.semibold))
                .foregroundColor(BugeyeTheme.textPrimary)
            Text(message)
                .font(.footnote)
                .multilineTextAlignment(.center)
                .foregroundColor(BugeyeTheme.textSecondary)
            Spacer()
        }
        .padding(.horizontal, 32)
        .frame(maxWidth: .infinity)
    }
}

struct Banner: View {
    let text: String
    var color: Color = BugeyeTheme.warning

    var body: some View {
        Text(text)
            .font(.footnote)
            .foregroundColor(color)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(10)
            .background(color.opacity(0.12))
            .cornerRadius(8)
    }
}

struct SearchField: View {
    @Binding var text: String
    let placeholder: String

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .foregroundColor(BugeyeTheme.textSecondary)
            TextField("", text: $text)
                .placeholder(shown: text.isEmpty, text: placeholder)
                .foregroundColor(BugeyeTheme.textPrimary)
                .tint(BugeyeTheme.accent)
                .autocapitalization(.none)
                .disableAutocorrection(true)
                .submitLabel(.search)
                .onSubmit { UIApplication.shared.dismissKeyboard() }
                .accessibilityIdentifier("bugeye.search")
            if !text.isEmpty {
                Button {
                    text = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
            }
        }
        .padding(10)
        .background(BugeyeTheme.surface)
        .cornerRadius(10)
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }
}

struct SectionTitle: View {
    let title: String

    init(_ title: String) {
        self.title = title
    }

    var body: some View {
        Text(title.uppercased())
            .font(.caption2.weight(.semibold))
            .foregroundColor(BugeyeTheme.textSecondary)
            .padding(.top, 4)
    }
}

struct KeyValueList: View {
    let pairs: [(key: String, value: String)]

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(pairs.enumerated()), id: \.offset) { _, pair in
                VStack(alignment: .leading, spacing: 1) {
                    Text(pair.key)
                        .font(.caption.weight(.semibold).monospaced())
                        .foregroundColor(BugeyeTheme.accent)
                    Text(pair.value.isEmpty ? "\"\"" : pair.value)
                        .font(.caption.monospaced())
                        .foregroundColor(BugeyeTheme.textPrimary)
                        .textSelection(.enabled)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(BugeyeTheme.surface)
        .cornerRadius(8)
    }
}

struct TypedValueList: View {
    let pairs: [(key: String, value: EventValue)]

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(pairs.enumerated()), id: \.offset) { _, pair in
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 6) {
                        Text(pair.key)
                            .font(.caption.weight(.semibold).monospaced())
                            .foregroundColor(BugeyeTheme.accent)
                        Text(pair.value.typeName)
                            .font(.caption2)
                            .foregroundColor(BugeyeTheme.textMuted)
                    }
                    Text(pair.value.displayText.isEmpty ? "\"\"" : pair.value.displayText)
                        .font(.caption.monospaced())
                        .foregroundColor(BugeyeTheme.textPrimary)
                        .textSelection(.enabled)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(BugeyeTheme.surface)
        .cornerRadius(8)
    }
}

/// A cover, not a push: a rebuilt row tears down a NavigationLink and pops the screen mid-inspection.
struct CoverNavigation<Content: View>: View {
    let onBack: () -> Void
    @ViewBuilder let content: () -> Content

    var body: some View {
        NavigationView {
            content()
                .toolbar {
                    ToolbarItem(placement: .navigationBarLeading) {
                        Button(action: onBack) {
                            Image(systemName: "chevron.left")
                                .font(.body.weight(.semibold))
                                .foregroundColor(BugeyeTheme.accent)
                        }
                        .accessibilityLabel("Back")
                    }
                }
        }
        .navigationViewStyle(.stack)
        .preferredColorScheme(.dark)
    }
}

private struct Toast: ViewModifier {
    @Binding var text: String?

    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            if let text {
                Text(text)
                    .font(.footnote.weight(.semibold))
                    .foregroundColor(.black)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(BugeyeTheme.accent)
                    .cornerRadius(18)
                    .padding(.bottom, 24)
                    .id(text)
                    .onAppear {
                        DispatchQueue.main.asyncAfter(deadline: .now() + 1.6) {
                            withAnimation { self.text = nil }
                        }
                    }
            }
        }
    }
}

extension View {
    func bugeyeToast(_ text: Binding<String?>) -> some View {
        modifier(Toast(text: text))
    }

    func bugeyeScreen(title: String) -> some View {
        frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(BugeyeTheme.background.ignoresSafeArea())
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
    }
}

extension View {
    /// Explicit colour: placeholders on custom dark surfaces inherit theme colours and can go invisible.
    func placeholder(shown: Bool, text: String) -> some View {
        overlay(alignment: .leading) {
            if shown {
                Text(text)
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .allowsHitTesting(false)
            }
        }
    }
}

extension View {
    func bugeyeCard() -> some View {
        frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            .background(BugeyeTheme.surface)
            .cornerRadius(12)
    }
}

extension UIApplication {
    func dismissKeyboard() {
        sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }
}

extension View {
    /// Drag the list to put the keyboard away; otherwise the next row tap is spent closing it.
    @ViewBuilder
    func dismissesKeyboardOnScroll() -> some View {
        if #available(iOS 16, *) {
            scrollDismissesKeyboard(.immediately)
        } else {
            simultaneousGesture(
                DragGesture(minimumDistance: 8).onChanged { _ in UIApplication.shared.dismissKeyboard() })
        }
    }
}
