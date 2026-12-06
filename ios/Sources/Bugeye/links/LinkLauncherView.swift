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
        Group {
            if links.isEmpty {
                EmptyState(
                    systemImage: "link", title: "No links registered",
                    message: "Call Bugeye.setLinks and they appear here.")
            } else {
                VStack(spacing: 0) {
                    ScreenScroll {
                        Text(
                            "Pick a link and hit Trigger. The tools close and the link opens exactly as a real one would."
                        )
                        .font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)

                        VStack(alignment: .leading, spacing: Space.s16) {
                            FieldGroup(label: "Link", accessory: { EmptyView() }) {
                                Menu {
                                    SwiftUI.Picker("Link", selection: $selection) {
                                        ForEach(Array(links.enumerated()), id: \.offset) { index, link in
                                            Text(link.title).tag(index)
                                        }
                                    }
                                } label: {
                                    HStack {
                                        Text(links.indices.contains(selection) ? links[selection].title : "")
                                            .font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                                        Spacer()
                                        Image(systemName: "chevron.up.chevron.down").font(.bugeye(.supporting))
                                            .foregroundColor(BugeyeTheme.textTertiary)
                                    }
                                    .padding(.horizontal, Space.s16).frame(minHeight: 44)
                                    .background(BugeyeTheme.canvas, in: Capsule())
                                    .overlay(Capsule().stroke(BugeyeTheme.border, lineWidth: 1))
                                }
                                .accessibilityIdentifier("bugeye.links.picker")
                            }
                            FieldGroup(label: "Query params (optional)", accessory: { EmptyView() }) {
                                TextField("", text: $params)
                                    .placeholder(shown: params.isEmpty, text: "id=123&…")
                                    .font(.bugeye(.mono)).foregroundColor(BugeyeTheme.textPrimary)
                                    .tint(BugeyeTheme.accentText)
                                    .autocapitalization(.none).disableAutocorrection(true).keyboardType(.URL)
                                    .padding(.horizontal, Space.s16).frame(minHeight: 44)
                                    .background(BugeyeTheme.canvas, in: Capsule())
                                    .overlay(Capsule().stroke(BugeyeTheme.border, lineWidth: 1))
                            }
                        }
                        .bugeyeCard()

                        CodeBlock(
                            title: "Will open",
                            text: AttributedString(
                                resolved?.absoluteString ?? "Not a valid URL — check the query params"))
                    }
                    FooterBar {
                        BugeyeButton(title: "Trigger", symbol: "arrow.up.right", action: trigger).disabled(
                            resolved == nil)
                    }
                }
            }
        }
        .bugeyeScreen(title: "Links", subtitle: counted(links.count, "link"))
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
