import SwiftUI

/// Home's gear: Bugeye's own settings. Today that is the AI bridge.
struct SettingsView: View {
    @ObservedObject var bridge: AIBridge = .shared
    @StateObject private var copier = Copier()
    @State private var confirmingRegenerate = false

    var body: some View {
        ScreenScroll {
            SectionLabel("AI bridge")
            VStack(alignment: .leading, spacing: Space.s8) {
                Toggle(
                    isOn: Binding(get: { bridge.isEnabled }, set: { bridge.setEnabled($0) })
                ) {
                    Text("AI bridge").font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                }
                .toggleStyle(BugeyeToggleStyle())
                .accessibilityIdentifier("bugeye.settings.bridge")
                Text(
                    "Lets an AI agent on your computer read this app's network calls, events, crashes, flags and mock rules, and change flags and mock rules once you allow it. Secrets stay masked. Off by default."
                )
                .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                if bridge.isEnabled, !bridge.isLoopbackOnly {
                    Text(
                        "On a device the bridge is read-only and reaches only your Wi-Fi: the token travels unencrypted, so changing flags and mock rules is switched off. Use the Simulator for that."
                    )
                    .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                    .accessibilityIdentifier("bugeye.settings.readOnly")
                }
                if bridge.isEnabled {
                    Text(statusText).font(.bugeye(.supporting)).foregroundColor(statusTone)
                        .accessibilityIdentifier("bugeye.settings.status")
                }
            }
            .bugeyeCard()

            if bridge.isEnabled { tokenCard }
            // Still reachable with the bridge off, so a change an agent made can always be undone.
            if bridge.isEnabled || !bridge.audit.changes.isEmpty {
                NavigationLink(destination: AIChangesView(bridge: bridge)) {
                    HStack {
                        Text("AI changes").font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                        Spacer()
                        Text("\(bridge.audit.revertableCount)").font(.bugeye(.supporting))
                            .foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
                        Image(systemName: "chevron.right").font(.system(size: 12, weight: .semibold))
                            .foregroundColor(BugeyeTheme.textSecondary)
                    }
                    .bugeyeCard().contentShape(Rectangle())
                }
                .buttonStyle(PressableStyle())
                .accessibilityIdentifier("bugeye.settings.changes")
            }
        }
        .bugeyeScreen(title: "Settings", trailing: { AIConnectedChip(bridge: bridge) })
        .alert("Make a new token?", isPresented: $confirmingRegenerate) {
            Button("Cancel", role: .cancel) {}
            Button("Make new token", role: .destructive) { bridge.regenerateToken() }
        } message: {
            Text("Agents using the old token stop working until you give them the new one.")
        }
    }

    private var tokenCard: some View {
        VStack(alignment: .leading, spacing: Space.s12) {
            VStack(alignment: .leading, spacing: Space.s2) {
                Text("Token").font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary)
                Text("Give it to the agent as BUGEYE_TOKEN.").font(.bugeye(.supporting))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            Text(maskedToken).font(.bugeye(.mono)).foregroundColor(BugeyeTheme.textPrimary)
                .accessibilityLabel("Token, hidden")
            HStack(spacing: Space.s12) {
                BugeyeButton(
                    title: copier.isCopied("token") ? "Copied" : "Copy", symbol: "doc.on.doc", kind: .outline,
                    small: true, identifier: "bugeye.settings.copyToken", swaps: true
                ) { copier.copy(bridge.token.value, as: "token") }
                BugeyeButton(
                    title: "Regenerate", symbol: "arrow.triangle.2.circlepath", kind: .outline, small: true,
                    identifier: "bugeye.settings.regenerate"
                ) { confirmingRegenerate = true }
            }
        }
        .bugeyeCard()
    }

    private var maskedToken: String { Redactor.mask + bridge.token.value.suffix(4) }

    private var statusText: String {
        switch bridge.status {
        case .off: return "Off"
        case .starting: return "Starting…"
        case .running(let port):
            return bridge.isLoopbackOnly
                ? "Listening on 127.0.0.1:\(port)"
                : "Listening on the local network, port \(port), as \(BridgeServer.serviceType)"
        case .waiting(let why), .failed(let why): return why
        }
    }

    private var statusTone: Color {
        switch bridge.status {
        case .running: return BugeyeTheme.textSecondary
        case .waiting, .failed: return BugeyeTheme.warningText
        default: return BugeyeTheme.textSecondary
        }
    }
}

/// Shown while an agent has called recently.
struct AIConnectedChip: View {
    @ObservedObject var bridge: AIBridge

    var body: some View {
        if let client = bridge.connectedClient {
            HStack(spacing: Space.s6) {
                Circle().fill(BugeyeTheme.accentText).frame(width: 8, height: 8)
                Text("AI connected").font(.bugeye(.supportingStrong))
            }
            .foregroundColor(BugeyeTheme.accentText)
            .padding(.horizontal, Space.s12).frame(height: 32)
            .background(BugeyeTheme.accentSubtle, in: Capsule())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("AI connected: \(client)")
            .accessibilityIdentifier("bugeye.aiChip")
        }
    }
}

struct AIChangesView: View {
    @ObservedObject var bridge: AIBridge
    @ObservedObject private var audit: BridgeAudit
    @State private var confirmingRevert = false

    init(bridge: AIBridge = .shared) {
        self.bridge = bridge
        _audit = ObservedObject(wrappedValue: bridge.audit)
    }

    var body: some View {
        ScreenScroll {
            if audit.changes.isEmpty {
                EmptyState(
                    systemImage: "sparkles", title: "No AI changes",
                    message: "Flags and mock rules an agent changes are listed here, and Revert all undoes them.")
            } else {
                ListCard {
                    DividedRows(data: audit.changes) { change in row(change) }
                }
                BugeyeButton(
                    title: "Revert all", symbol: "arrow.uturn.backward", kind: .outline, small: true,
                    identifier: "bugeye.changes.revertAll"
                ) { confirmingRevert = true }
                .disabled(audit.revertableCount == 0)
                .frame(maxWidth: .infinity)
            }
        }
        .bugeyeScreen(
            title: "AI changes", subtitle: "\(audit.revertableCount) to revert"
        )
        .alert("Revert all AI changes?", isPresented: $confirmingRevert) {
            Button("Cancel", role: .cancel) {}
            Button("Revert all", role: .destructive) { bridge.revertAll() }
        } message: {
            Text("Flags go back to how they were, and mock rules it added are removed or restored.")
        }
    }

    private func row(_ change: BridgeChange) -> some View {
        VStack(alignment: .leading, spacing: Space.s4) {
            Text(change.detail).font(.bugeye(.bodyStrong))
                .foregroundColor(change.isReverted ? BugeyeTheme.textSecondary : BugeyeTheme.textPrimary)
            HStack(spacing: Space.s6) {
                Text("\(change.client) · \(Text(change.timestamp, style: .time))")
                    .font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                if change.isReverted { Tag(text: "Reverted") }
            }
        }
        .padding(Space.s16).frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// The on-device question before an agent's first write.
enum BridgePrompt {
    static func message(for client: String) -> String { "Allow \(client) to change mock rules and flags?" }

    @discardableResult
    static func present(client: String, answer: @escaping (Bool) -> Void) -> Bool {
        guard let host = PresentationHostResolver.live.resolve(), let top = topController(in: host) else {
            return false
        }
        let alert = UIAlertController(
            title: message(for: client),
            message:
                "It can switch flags and add, turn on or off, or delete mock rules. Undo it any time under Settings, AI changes. Approval ends in an hour.",
            preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "Don’t allow", style: .cancel) { _ in answer(false) })
        alert.addAction(UIAlertAction(title: "Allow", style: .default) { _ in answer(true) })
        top.present(alert, animated: true)
        return true
    }

    /// Bugeye's tools while they are open, so the question is not hidden behind them; else the app's window.
    private static func topController(in host: PresentationHost) -> UIViewController? {
        let tools = host.scene?.windows.first { $0 is ToolsWindow && !$0.isHidden }
        guard let window = tools ?? host.appWindow ?? host.keyWindow, var top = window.rootViewController else {
            return nil
        }
        while let presented = top.presentedViewController { top = presented }
        return top
    }
}
