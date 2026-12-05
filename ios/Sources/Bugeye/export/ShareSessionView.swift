import SwiftUI

/// The sheet behind "Share session": a note, two switches, and Share.
struct ShareSessionView: View {
    let onDone: () -> Void

    @State private var note = ""
    @State private var attachScreenshot = true
    @State private var includeSecrets = false
    @State private var isWorking = false
    @State private var errorText: String?

    private var hasScreenshot: Bool { OverlayPresenter.shared.appScreenshot != nil }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("Bundles network calls, events, crashes, web history, launch timing, flags and mock rules into one .bugeye file.")
                        .font(.footnote)
                        .foregroundColor(BugeyeTheme.textSecondary)

                    SectionTitle("Note")
                    TextField("", text: $note)
                        .placeholder(shown: note.isEmpty, text: "What were you doing? (optional)")
                        .foregroundColor(BugeyeTheme.textPrimary)
                        .tint(BugeyeTheme.accent)
                        .padding(10)
                        .background(BugeyeTheme.surface)
                        .cornerRadius(10)
                        .accessibilityIdentifier("bugeye.share.note")

                    Toggle("Attach screenshot", isOn: $attachScreenshot)
                        .disabled(!hasScreenshot)
                        .accessibilityIdentifier("bugeye.share.screenshot")
                    if !hasScreenshot {
                        Text("No screenshot of the app was taken when the tools opened.")
                            .font(.caption)
                            .foregroundColor(BugeyeTheme.textSecondary)
                    }

                    Toggle("Include secrets", isOn: $includeSecrets)
                        .accessibilityIdentifier("bugeye.share.secrets")
                    if includeSecrets {
                        Banner(text: "Tokens, cookies and passwords are NOT hidden in this file. Share it only with people who may see them.")
                    }

                    if let errorText {
                        Banner(text: errorText, color: BugeyeTheme.error)
                    }

                    Button(action: share) {
                        Text(isWorking ? "Preparing…" : "Share")
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(.black)
                            .frame(maxWidth: .infinity)
                            .padding(12)
                            .background(BugeyeTheme.accent)
                            .cornerRadius(10)
                    }
                    .disabled(isWorking)
                    .accessibilityIdentifier("bugeye.share.go")
                }
                .padding(16)
            }
            .background(BugeyeTheme.background.ignoresSafeArea())
            .navigationTitle("Share session")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button("Cancel", action: onDone).foregroundColor(BugeyeTheme.accent)
                }
            }
        }
        .navigationViewStyle(.stack)
        .preferredColorScheme(.dark)
        .accentColor(BugeyeTheme.accent)
    }

    private func share() {
        isWorking = true
        errorText = nil
        let snapshot = SessionSnapshot.current()
        let screenshot = attachScreenshot ? OverlayPresenter.shared.appScreenshot : nil
        let trimmed = note.trimmingCharacters(in: .whitespacesAndNewlines)
        let secrets = includeSecrets
        let exporter = SessionExporter()
        DispatchQueue.global(qos: .userInitiated).async {
            let result = Result {
                try exporter.export(snapshot, options: SessionExportOptions(
                    notes: trimmed.isEmpty ? nil : trimmed,
                    screenshot: screenshot?.pngData(),
                    includeSecrets: secrets))
            }
            DispatchQueue.main.async {
                isWorking = false
                switch result {
                case .success(let url): OverlayPresenter.shared.share(fileURL: url)
                case .failure: errorText = "Could not build the session file."
                }
            }
        }
    }
}
