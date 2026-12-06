import SwiftUI

struct StackView: View {
    let title: String
    let frames: [StackFrame]
    @State private var toast: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text(title)
                    .font(.bugeye(.footnote, .semibold))
                    .foregroundColor(BugeyeTheme.textPrimary)
                if frames.isEmpty {
                    Banner(text: "Could not capture this thread — it may have exited.")
                } else {
                    if let culprit = frames.first(where: \.isInformativeAppFrame) {
                        Banner(text: "Topmost app frame: \(culprit.symbol ?? culprit.line)", color: BugeyeTheme.accent)
                    }
                    Button {
                        UIPasteboard.general.string = frames.map(\.line).joined(separator: "\n")
                        withAnimation { toast = "Stack copied" }
                    } label: {
                        Label("Copy stack", systemImage: "doc.on.doc")
                            .font(.bugeye(.footnote, .semibold))
                            .foregroundColor(BugeyeTheme.accent)
                    }
                    ForEach(frames, id: \.index) { frame in
                        FrameRow(frame: frame)
                    }
                    Text(
                        "Symbols come from the binary's own tables. In a stripped (Release) build they may be approximate — the image offset (0x…) is exact and can be symbolicated with the dSYM."
                    )
                    .font(.bugeye(.caption2))
                    .foregroundColor(BugeyeTheme.textSecondary)
                }
            }
            .padding(16)
        }
        .bugeyeScreen(title: "Stack")
        .bugeyeToast($toast)
    }
}

struct FrameRow: View {
    let frame: StackFrame

    var body: some View {
        HStack(alignment: .top, spacing: 8) {
            Text("\(frame.index)")
                .font(.bugeye(.caption2).monospacedDigit())
                .foregroundColor(BugeyeTheme.textSecondary)
                .frame(width: 22, alignment: .trailing)
            VStack(alignment: .leading, spacing: 1) {
                Text(frame.symbol ?? String(format: "0x%llx", UInt64(frame.imageOffset)))
                    .font(.caption.monospaced().weight(frame.isAppCode ? .semibold : .regular))
                    .foregroundColor(frame.isAppCode ? BugeyeTheme.accent : BugeyeTheme.textPrimary)
                    .textSelection(.enabled)
                Text(frame.image)
                    .font(.bugeye(.caption2))
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
        }
    }
}

struct ProfileView: View {
    @ObservedObject private var profiler = SamplingProfiler.shared
    @State private var bySelf = true
    @State private var appOnly = false
    @State private var toast: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                if profiler.isRunning {
                    ProgressView(value: profiler.progress)
                        .tint(BugeyeTheme.accent)
                    Text("Profiling… do the slow thing in the app now.")
                        .font(.bugeye(.footnote))
                        .foregroundColor(BugeyeTheme.textSecondary)
                } else if let result = profiler.result {
                    resultView(result)
                } else {
                    Text("No profile yet.").font(.bugeye(.footnote)).foregroundColor(BugeyeTheme.textSecondary)
                }
            }
            .padding(16)
        }
        .bugeyeScreen(title: "Profile")
        .bugeyeToast($toast)
    }

    @ViewBuilder
    private func resultView(_ result: ProfileResult) -> some View {
        Text("\(result.threadName) · \(result.sampleCount) samples over \(String(format: "%.1f", result.duration)) s")
            .font(.bugeye(.footnote, .semibold))
            .foregroundColor(BugeyeTheme.textPrimary)
        if result.sampleCount == 0 {
            Banner(text: "No samples — the thread exited before profiling started.")
        } else {
            Text(result.summary)
                .font(.bugeye(.caption, .semibold))
                .foregroundColor(
                    result.percent(result.blockedSamples) > 10 ? BugeyeTheme.burst : BugeyeTheme.textPrimary)
            if result.threadName == "main", result.percent(result.blockedSamples) > 10 {
                Banner(
                    text: """
                        The main thread spent time blocked outside its run loop — waiting on a lock, semaphore or \
                        I/O. That is a freeze: check Total for the app function that was waiting.
                        """)
            }
        }
        SwiftUI.Picker("Rank by", selection: $bySelf) {
            Text("Self").tag(true)
            Text("Total").tag(false)
        }
        .pickerStyle(.segmented)
        Toggle("App code only", isOn: $appOnly)
            .font(.bugeye(.footnote))
            .foregroundColor(BugeyeTheme.textPrimary)
            .tint(BugeyeTheme.accent)
        Text(
            bySelf
                ? "Self: the function was on top of the stack — doing the work itself. Waiting in the kernel is left out."
                : "Total: it was anywhere in the stack — it, or something it called, was doing the work."
        )
        .font(.bugeye(.caption))
        .foregroundColor(BugeyeTheme.textSecondary)
        Button {
            UIPasteboard.general.string = result.report
            withAnimation { toast = "Profile copied" }
        } label: {
            Label("Copy report", systemImage: "doc.on.doc")
                .font(.bugeye(.footnote, .semibold))
                .foregroundColor(BugeyeTheme.accent)
        }
        let rows = (bySelf ? result.bySelf : result.entries).filter { !appOnly || $0.isAppCode }.prefix(40)
        ForEach(Array(rows)) { entry in
            entryRow(entry, percent: result.percent(bySelf ? entry.selfSamples : entry.totalSamples))
        }
    }

    private func entryRow(_ entry: ProfileEntry, percent: Double) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(alignment: .top) {
                Text(String(format: "%5.1f%%", percent))
                    .font(.bugeye(.caption, .semibold).monospacedDigit())
                    .foregroundColor(percent > 20 ? BugeyeTheme.burst : BugeyeTheme.textPrimary)
                    .frame(width: 54, alignment: .leading)
                VStack(alignment: .leading, spacing: 1) {
                    Text(entry.function)
                        .font(.caption.monospaced())
                        .foregroundColor(entry.isAppCode ? BugeyeTheme.accent : BugeyeTheme.textPrimary)
                        .lineLimit(3)
                    Text(entry.image)
                        .font(.bugeye(.caption2))
                        .foregroundColor(BugeyeTheme.textSecondary)
                }
            }
            GeometryReader { proxy in
                Rectangle()
                    .fill(entry.isAppCode ? BugeyeTheme.accent : BugeyeTheme.textSecondary)
                    .frame(width: proxy.size.width * CGFloat(min(percent, 100) / 100))
            }
            .frame(height: 3)
        }
        .padding(.vertical, 2)
    }
}
