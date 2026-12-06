import SwiftUI
import UIKit

struct LinkLauncherView: View {
    private let links = LinkBook.links

    @State private var selection = 0
    @State private var params = ""

    static func url(base: String, params: String) -> URL? {
        let trimmed = params.trimmingCharacters(in: .whitespacesAndNewlines)
        let query = String(trimmed.drop(while: { $0 == "?" || $0 == "&" }))
        guard !query.isEmpty else { return URL(string: base) }
        return URL(string: base + (base.contains("?") ? "&" : "?") + query)
    }

    private var resolved: URL? {
        guard links.indices.contains(selection) else { return nil }
        return Self.url(base: links[selection].url, params: params)
    }

    var body: some View {
        ScrollView {
            if links.isEmpty {
                EmptyState(
                    systemImage: "link",
                    title: "No links registered",
                    message: "Call Bugeye.setLinks and they appear here."
                )
                .padding(.top, 40)
            } else {
                VStack(alignment: .leading, spacing: 14) {
                    Text("Pick a link and hit Trigger. The tools close and the link opens exactly as a real one would.")
                        .font(.bugeye(.footnote))
                        .foregroundColor(BugeyeTheme.textSecondary)

                    section("Link") {
                        Menu {
                            SwiftUI.Picker("Link", selection: $selection) {
                                ForEach(Array(links.enumerated()), id: \.offset) { index, link in
                                    Text(link.title).tag(index)
                                }
                            }
                        } label: {
                            HStack {
                                Text(links.indices.contains(selection) ? links[selection].title : "")
                                    .font(.footnote.monospaced())
                                    .foregroundColor(BugeyeTheme.textPrimary)
                                Spacer()
                                Image(systemName: "chevron.up.chevron.down")
                                    .font(.bugeye(.caption))
                                    .foregroundColor(BugeyeTheme.textSecondary)
                            }
                            .padding(10)
                            .background(BugeyeTheme.surfaceRaised)
                            .cornerRadius(8)
                        }
                        .accessibilityIdentifier("bugeye.links.picker")
                    }

                    section("Query params (optional)") {
                        TextField("", text: $params)
                            .placeholder(shown: params.isEmpty, text: "id=123&…")
                            .font(.footnote.monospaced())
                            .foregroundColor(BugeyeTheme.textPrimary)
                            .tint(BugeyeTheme.accent)
                            .autocapitalization(.none)
                            .disableAutocorrection(true)
                            .keyboardType(.URL)
                            .padding(10)
                            .background(BugeyeTheme.surfaceRaised)
                            .cornerRadius(8)
                    }

                    section("Will open") {
                        Text(resolved?.absoluteString ?? "Not a valid URL — check the query params")
                            .font(.footnote.monospaced())
                            .foregroundColor(resolved == nil ? BugeyeTheme.error : BugeyeTheme.accent)
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(10)
                            .background(BugeyeTheme.surface)
                            .cornerRadius(8)
                    }

                    Button(action: trigger) {
                        Text("Trigger")
                            .font(.bugeye(.subheadline, .semibold))
                            .foregroundColor(BugeyeTheme.onAccent)
                            .frame(maxWidth: .infinity)
                            .padding(12)
                            .background(resolved == nil ? BugeyeTheme.textSecondary : BugeyeTheme.accent)
                            .cornerRadius(10)
                    }
                    .disabled(resolved == nil)
                }
                .padding(16)
            }
        }
        .bugeyeScreen(title: "Links")
    }

    private func section<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title.uppercased())
                .font(.bugeye(.caption2, .semibold))
                .foregroundColor(BugeyeTheme.textSecondary)
            content()
        }
    }

    private func trigger() {
        guard let url = resolved else { return }
        // Close first, or the tools window hides where the link lands; a refusal reopens it.
        OverlayPresenter.shared.hide()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) {
            UIApplication.shared.open(url, options: [:]) { opened in
                if !opened { OverlayPresenter.shared.show() }
            }
        }
    }
}
