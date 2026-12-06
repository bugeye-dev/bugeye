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
        NavigationStack {
            VStack(spacing: 0) {
                ScreenScroll {
                    Text(
                        "Bundles network calls, events, crashes, WebView history, launch stats, flags and mock rules into one .bugeye file."
                    )
                    .font(.bugeye(.body)).foregroundColor(BugeyeTheme.textSecondary)
                    Text("Crash messages and stack traces are the app’s own text and are not masked.")
                        .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                        .accessibilityIdentifier("bugeye.share.crashNote")

                    VStack(alignment: .leading, spacing: Space.s16) {
                        FieldGroup(label: "Note", accessory: { EmptyView() }) {
                            TextField("", text: $note)
                                .placeholder(shown: note.isEmpty, text: "What were you doing? (optional)")
                                .font(.bugeye(.search)).foregroundColor(BugeyeTheme.textPrimary)
                                .tint(BugeyeTheme.accentText)
                                .padding(.horizontal, Space.s16).frame(minHeight: 44)
                                .background(BugeyeTheme.canvas, in: Capsule())
                                .overlay(Capsule().stroke(BugeyeTheme.border, lineWidth: 1))
                                .accessibilityIdentifier("bugeye.share.note")
                        }
                        VStack(alignment: .leading, spacing: Space.s4) {
                            Toggle(
                                isOn: Binding(
                                    get: { attachScreenshot && hasScreenshot }, set: { attachScreenshot = $0 })
                            ) {
                                Text("Attach screenshot").font(.bugeye(.bodyStrong))
                                    .foregroundColor(BugeyeTheme.textPrimary)
                            }
                            .toggleStyle(BugeyeToggleStyle())
                            .disabled(!hasScreenshot)
                            .accessibilityIdentifier("bugeye.share.screenshot")
                            Text(
                                hasScreenshot
                                    ? "Shows the screen as it was. Not masked."
                                    : "No screenshot of the app is available: it is taken when the tools open and dropped after an export."
                            )
                            .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                            .accessibilityIdentifier("bugeye.share.screenshotNote")
                        }
                        Toggle(isOn: $includeSecrets) {
                            Text("Include secrets").font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                        }
                        .toggleStyle(BugeyeToggleStyle())
                        .accessibilityIdentifier("bugeye.share.secrets")
                    }
                    .bugeyeCard()

                    if includeSecrets {
                        Callout(
                            symbol: "exclamationmark.triangle", tone: .danger, title: "Secrets are not hidden",
                            message:
                                "Tokens, cookies and passwords are NOT hidden in this file. Share it only with people who may see them."
                        )
                    }

                    if let errorText {
                        Callout(symbol: "exclamationmark.circle", tone: .danger, title: errorText)
                    }
                }
                FooterBar {
                    BugeyeButton(
                        title: isWorking ? "Preparing…" : "Share", symbol: "square.and.arrow.up",
                        identifier: "bugeye.share.go", action: share
                    )
                    .disabled(isWorking)
                }
            }
            .bugeyeScreen(title: "Share session", back: false) {
                BarButton(symbol: "xmark", label: "Cancel") {
                    job?.cancel()
                    onDone()
                }
            }
        }
        .onDisappear { job?.cancel() }
        .tint(BugeyeTheme.accentText)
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
