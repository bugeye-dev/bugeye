import SwiftUI

final class ExportJob {
    private let lock = NSLock()
    private var cancelled = false

    var isCancelled: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cancelled
    }

    func cancel() {
        lock.lock()
        cancelled = true
        lock.unlock()
    }
}

struct ShareSessionView: View {
    let onDone: () -> Void

    @State private var note = ""
    // Off by default: a screenshot can show secrets and is never masked.
    @State private var attachScreenshot = false
    @State private var includeSecrets = false
    @State private var isWorking = false
    @State private var errorText: String?
    /// Cancel marks it, so its result is dropped instead of opening a late share sheet.
    @State private var job: ExportJob?

    private var hasScreenshot: Bool { OverlayPresenter.shared.appScreenshot != nil }

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text(
                        "Bundles network calls, events, crashes, WebView history, launch stats, flags and mock rules into one .bugeye file."
                    )
                    .font(.bugeye(.footnote))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    Text("Crash messages and stack traces are the app’s own text and are not masked.")
                        .font(.bugeye(.caption))
                        .foregroundColor(BugeyeTheme.textSecondary)
                        .accessibilityIdentifier("bugeye.share.crashNote")

                    SectionTitle("Note")
                    TextField("", text: $note)
                        .placeholder(shown: note.isEmpty, text: "What were you doing? (optional)")
                        .foregroundColor(BugeyeTheme.textPrimary)
                        .tint(BugeyeTheme.accent)
                        .padding(10)
                        .background(BugeyeTheme.surface)
                        .cornerRadius(10)
                        .accessibilityIdentifier("bugeye.share.note")

                    Toggle(
                        "Attach screenshot",
                        isOn: Binding(get: { attachScreenshot && hasScreenshot }, set: { attachScreenshot = $0 })
                    )
                    .tint(BugeyeTheme.accent)
                    .disabled(!hasScreenshot)
                    .accessibilityIdentifier("bugeye.share.screenshot")
                    Text(
                        hasScreenshot
                            ? "Shows the screen as it was. Not masked."
                            : "No screenshot of the app is available: it is taken when the tools open and dropped after an export."
                    )
                    .font(.bugeye(.caption))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .accessibilityIdentifier("bugeye.share.screenshotNote")

                    Toggle("Include secrets", isOn: $includeSecrets)
                        .tint(BugeyeTheme.accent)
                        .accessibilityIdentifier("bugeye.share.secrets")
                    if includeSecrets {
                        Banner(
                            text:
                                "Tokens, cookies and passwords are NOT hidden in this file. Share it only with people who may see them."
                        )
                    }

                    if let errorText {
                        Banner(text: errorText, color: BugeyeTheme.error)
                    }

                    Button(action: share) {
                        Text(isWorking ? "Preparing…" : "Share")
                            .font(.bugeye(.subheadline, .semibold))
                            .foregroundColor(BugeyeTheme.onAccent)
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
                    Button("Cancel") {
                        job?.cancel()
                        onDone()
                    }
                    .foregroundColor(BugeyeTheme.accent)
                }
            }
        }
        .navigationViewStyle(.stack)
        .onDisappear { job?.cancel() }
        .preferredColorScheme(.dark)
        .accentColor(BugeyeTheme.accent)
    }

    private func share() {
        isWorking = true
        errorText = nil
        let snapshot = SessionSnapshot.current()
        let screenshot = attachScreenshot && hasScreenshot ? OverlayPresenter.shared.appScreenshot : nil
        let trimmed = note.trimmingCharacters(in: .whitespacesAndNewlines)
        let secrets = includeSecrets
        let exporter = SessionExporter()
        let job = ExportJob()
        self.job = job
        DispatchQueue.global(qos: .userInitiated).async {
            let result = Result {
                try exporter.export(
                    snapshot,
                    options: SessionExportOptions(
                        notes: trimmed.isEmpty ? nil : trimmed,
                        screenshot: screenshot?.pngData(),
                        includeSecrets: secrets))
            }
            DispatchQueue.main.async {
                guard !job.isCancelled else {
                    if case .success(let url) = result { ExportFiles.discard(url) }
                    return
                }
                isWorking = false
                switch result {
                case .success(let url):
                    OverlayPresenter.shared.discardScreenshot()
                    OverlayPresenter.shared.share(fileURL: url)
                case .failure(let error):
                    errorText = Self.failureText(error)
                }
            }
        }
    }

    static func failureText(_ error: Error) -> String {
        let reason = error.localizedDescription.trimmingCharacters(in: .whitespacesAndNewlines)
        return reason.isEmpty ? "Could not build the session file." : "Could not build the session file: \(reason)."
    }
}
