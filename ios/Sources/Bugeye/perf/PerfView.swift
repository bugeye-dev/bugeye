import SwiftUI

struct PerfView: View {
    @ObservedObject private var monitor = PerfMonitor.shared
    @ObservedObject private var profiler = SamplingProfiler.shared
    @ObservedObject private var exceptions = CrashLog.shared
    @ObservedObject private var session = ExitWatch.shared
    @State private var shortFreezesOpen = false
    @State private var hudOn = PerfOverlay.shared.isEnabled
    @State private var threadForActions: ThreadInfo?
    @State private var capturedStack: CapturedStack?
    @State private var openRecord: CrashEntry?
    @State private var showingProfile = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Space.s16) {
                GaugesSection(
                    sample: monitor.latest, peakMB: monitor.peakFootprintMB,
                    thermal: monitor.thermalState, history: monitor.history, appFrameRate: monitor.appFrameRate)
                Toggle(
                    isOn: Binding(
                        get: { hudOn },
                        set: {
                            hudOn = $0; PerfOverlay.shared.isEnabled = $0
                        })
                ) {
                    Text("Show live CPU / MB / fps over the app")
                        .font(.bugeye(.body))
                        .foregroundColor(BugeyeTheme.textPrimary)
                }
                .toggleStyle(BugeyeToggleStyle())
                .bugeyeCard(padding: Space.s12)
                .accessibilityIdentifier("bugeye.performance.hud")

                threadsSection
                profilerSection
                freezesSection
                crashesSection
                memorySection
            }
            .padding(.horizontal, Space.gutter).padding(.bottom, Space.s24)
        }
        .bugeyeScreen(title: "Performance", subtitle: "Live while open")
        .onAppear {
            monitor.acquire()
            PerfAttention.shared.markSeen()
        }
        .onDisappear {
            monitor.release()
            PerfAttention.shared.markSeen()
        }
        .confirmationDialog(
            threadForActions?.name ?? "",
            isPresented: Binding(
                get: { threadForActions != nil }, set: { if !$0 { threadForActions = nil } }
            ), titleVisibility: .visible
        ) {
            if let thread = threadForActions {
                Button("Capture its stack now") { capture(thread) }
                Button("Profile it for 5 seconds") {
                    profiler.profile(threadId: thread.id, name: thread.name)
                    showingProfile = true
                }
            }
        }
        .sheet(item: $capturedStack) { stack in
            CoverNavigation(
                onBack: { capturedStack = nil },
                content: {
                    StackView(title: stack.title, frames: stack.frames)
                })
        }
        .sheet(isPresented: $showingProfile) {
            CoverNavigation(
                onBack: { showingProfile = false },
                content: {
                    ProfileView()
                })
        }
        .pushedDetail(item: $openRecord) { CrashDetailView(record: $0) }
    }

    // MARK: - Sections

    private var threadsSection: some View {
        VStack(alignment: .leading, spacing: Space.s8) {
            SectionHeader("Threads, busiest first")
            Text(
                "Tap a thread to see what it is running right now, or profile it to find the functions eating its time."
            )
            .font(.bugeye(.supporting))
            .foregroundColor(BugeyeTheme.textSecondary)
            ForEach(visibleThreads) { thread in
                Button {
                    threadForActions = thread
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: Space.s2) {
                            Text(thread.name)
                                .font(.bugeye(.mono))
                                .foregroundColor(thread.isMain ? BugeyeTheme.accentText : BugeyeTheme.textPrimary)
                                .lineLimit(1)
                            Text(thread.state).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                        }
                        Spacer()
                        Text(String(format: "%.1f%%", thread.cpuPercent))
                            .font(.bugeye(.bodyStrong).monospacedDigit())
                            .foregroundColor(thread.cpuPercent > 50 ? BugeyeTheme.warningText : BugeyeTheme.textPrimary)
                    }
                    .padding(.vertical, Space.s4)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
            if monitor.threads.isEmpty {
                Text("Sampling…").font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
            }
        }
        .bugeyeCard()
    }

    private var visibleThreads: [ThreadInfo] {
        var top = Array(monitor.threads.prefix(10))
        if !top.contains(where: \.isMain), let main = monitor.threads.first(where: \.isMain) {
            top.append(main)
        }
        return top
    }

    private var profilerSection: some View {
        VStack(alignment: .leading, spacing: Space.s8) {
            SectionHeader("Profiler")
            Text(
                "Samples a thread's stack 100× a second and ranks the functions it spent time in. Start it, then do the slow thing in the app."
            )
            .font(.bugeye(.supporting))
            .foregroundColor(BugeyeTheme.textSecondary)
            HStack(spacing: Space.s12) {
                BugeyeButton(
                    title: profiler.isRunning
                        ? "Profiling… \(Int(profiler.progress * 100))%" : "Profile main thread (5 s)",
                    small: true, identifier: "bugeye.performance.profileMain"
                ) {
                    profiler.profile(threadId: MachStats.mainThreadId, name: "main")
                    showingProfile = true
                }
                .disabled(profiler.isRunning)
                if profiler.result != nil {
                    BugeyeButton(title: "Last result", kind: .ghost, small: true) { showingProfile = true }
                }
            }
        }
        .bugeyeCard()
    }

    private var freezesSection: some View {
        let freezes = exceptions.records.filter { $0.kind == .hang }
        let short = freezes.filter(PerfAttention.isShortFreeze)
        let serious = freezes.filter { !PerfAttention.isShortFreeze($0) }
        return VStack(alignment: .leading, spacing: 6) {
            SectionHeader("Freezes (\(serious.count))")
            Text("700 ms or more raises the badge. The top frame is what blocked the main thread.")
                .font(.bugeye(.supporting))
                .foregroundColor(BugeyeTheme.textSecondary)
            if serious.isEmpty {
                Text("No freezes of 700 ms or more.").font(.bugeye(.body)).foregroundColor(BugeyeTheme.successText)
            }
            ForEach(serious.prefix(8)) { record in
                recordRow(
                    record, detail: record.details["duration-ms"].flatMap(Int.init).map { formatDuration(ms: $0) })
            }
            if !short.isEmpty {
                Button {
                    shortFreezesOpen.toggle()
                } label: {
                    HStack {
                        Text("Short freezes (\(short.count))")
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text(shortFreezesOpen ? "Hide" : "Show")
                    }
                    .font(.bugeye(.bodyStrong))
                    .foregroundColor(BugeyeTheme.textSecondary)
                    .padding(.vertical, 4)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                if shortFreezesOpen {
                    ForEach(short.prefix(8)) { record in
                        recordRow(
                            record,
                            detail: record.details["duration-ms"].flatMap(Int.init).map { formatDuration(ms: $0) })
                    }
                }
            }
        }
        .bugeyeCard()
    }

    private var crashesSection: some View {
        let crashes = exceptions.records.filter { [.uncaught, .crash, .abnormalExit].contains($0.kind) }
        return VStack(alignment: .leading, spacing: 6) {
            SectionHeader("Crashes & kills (\(crashes.count))")
            Text(previousSessionText)
                .font(.bugeye(.body))
                .foregroundColor(previousSessionColor)
            ForEach(crashes.prefix(8)) { record in
                recordRow(record, detail: nil)
            }
        }
        .bugeyeCard()
    }

    private var memorySection: some View {
        let sample = monitor.latest
        var pairs: [(key: String, value: String)] = [
            ("Now", sample.map { String(format: "%.0f MB", $0.footprintMB) } ?? "—"),
            ("Peak while watching", String(format: "%.0f MB", monitor.peakFootprintMB)),
            (
                "Headroom before iOS kills the app",
                sample?.availableMB.map { String(format: "%.0f MB", $0) } ?? "not limited on the simulator"
            ),
            ("Memory warnings this session", "\(monitor.memoryWarnings.count)")
        ]
        if let last = monitor.memoryWarnings.last {
            pairs.append(("Last warning", ExitWatch.dateFormatter.string(from: last)))
        }
        return VStack(alignment: .leading, spacing: 6) {
            SectionHeader("Memory")
            KeyValueList(pairs: pairs)
            Text(
                "This is the footprint iOS counts against the app's limit. Running out of headroom ends in a silent kill — it shows up above as \"Died in the foreground\" on the next launch."
            )
            .font(.bugeye(.supporting))
            .foregroundColor(BugeyeTheme.textSecondary)
        }
        .bugeyeCard()
    }

    private func recordRow(_ record: CrashEntry, detail: String?) -> some View {
        Button {
            openRecord = record
        } label: {
            HStack(spacing: Space.s12) {
                IconTile(symbol: record.kind.symbol, tone: record.kind.tone, radius: Radius.tile)
                VStack(alignment: .leading, spacing: Space.s2) {
                    Text(record.type).font(.bugeye(.bodyStrong)).foregroundColor(BugeyeTheme.textPrimary).lineLimit(1)
                    Text(ExitWatch.dateFormatter.string(from: record.timestamp)).font(.bugeye(.supporting))
                        .foregroundColor(BugeyeTheme.textSecondary).monospacedDigit()
                }
                Spacer()
                if let detail {
                    Text(detail).font(.bugeye(.supportingStrong).monospacedDigit()).foregroundColor(
                        BugeyeTheme.warningText)
                }
            }
            .padding(.vertical, Space.s4)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var previousSessionText: String {
        switch session.previous {
        case .unknown: return "Previous session: no record yet (first launch with this check)."
        case .clean: return "Previous session ended normally."
        case .crashed(let type): return "Previous session crashed: \(type)."
        case .killed(let marker): return "Previous session died in the foreground. \(ExitWatch.likelyCause(marker))"
        case .stoppedByDebugger:
            return
                "Previous session was stopped while a debugger was attached (Xcode's Stop button) — not recorded as a crash."
        }
    }

    private var previousSessionColor: Color {
        switch session.previous {
        case .crashed, .killed: return BugeyeTheme.dangerText
        case .clean: return BugeyeTheme.successText
        default: return BugeyeTheme.textSecondary
        }
    }

    private func capture(_ thread: ThreadInfo) {
        // Never from the thread being captured: main can't capture itself.
        DispatchQueue.global(qos: .userInitiated).async {
            let frames = MachStats.backtrace(ofThreadWithId: thread.id)
            DispatchQueue.main.async {
                capturedStack = CapturedStack(
                    title: "\(thread.name) — \(ExitWatch.dateFormatter.string(from: Date()))",
                    frames: frames)
            }
        }
    }
}

struct CapturedStack: Identifiable {
    let id = UUID()
    let title: String
    let frames: [StackFrame]
}

// MARK: - Gauges

private struct GaugesSection: View {
    let sample: PerfMonitor.Sample?
    let peakMB: Double
    let thermal: ProcessInfo.ThermalState
    let history: [PerfMonitor.Sample]
    let appFrameRate: Int?

    /// Bugeye's own frames are never counted, so while it is open this is the app's rate from before it opened.
    private var frameRate: Int? { sample?.fps ?? appFrameRate }

    private var frameRateCaption: String {
        if sample?.fps != nil || sample == nil { return "smooth is 60 / 120" }
        return appFrameRate != nil ? "Your app, before Bugeye opened" : "measured over your app"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                gauge(
                    "CPU", sample.map { String(format: "%.0f%%", $0.cpu) } ?? "—", "all threads, % of one core",
                    warn: (sample?.cpu ?? 0) > 90)
                gauge(
                    "Memory", sample.map { String(format: "%.0f MB", $0.footprintMB) } ?? "—",
                    sample?.availableMB.map { String(format: "%.0f MB left", $0) }
                        ?? String(format: "peak %.0f MB", peakMB),
                    warn: (sample?.availableMB ?? .infinity) < 150)
                gauge(
                    "Frame rate", frameRate.map { "\($0) fps" } ?? "—", frameRateCaption,
                    warn: (frameRate ?? 60) < 45)
            }
            .fixedSize(horizontal: false, vertical: true)
            HStack {
                Text("Thermal: \(Self.thermalText(thermal))")
                    .font(.bugeye(.supportingStrong))
                    .foregroundColor(
                        thermal == .serious || thermal == .critical ? BugeyeTheme.dangerText : BugeyeTheme.textSecondary
                    )
                Spacer()
                Text("last 2 min").font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
            }
            Sparkline(
                label: "CPU %", values: history.map(\.cpu), color: BugeyeTheme.accentText, zeroBased: true, minSpan: 10
            )
            .equatable()
            Sparkline(
                label: "Memory MB", values: history.map(\.footprintMB), color: BugeyeTheme.successText, minSpan: 20
            )
            .equatable()
        }
        .bugeyeCard()
    }

    private func gauge(_ title: String, _ value: String, _ caption: String, warn: Bool) -> some View {
        VStack(alignment: .leading, spacing: Space.s2) {
            Text(value).font(.bugeye(.sectionTitle).monospacedDigit())
                .foregroundColor(warn ? BugeyeTheme.warningText : BugeyeTheme.textPrimary)
                .lineLimit(1).minimumScaleFactor(0.6)
            Text(title).font(.bugeye(.supportingStrong)).foregroundColor(BugeyeTheme.textSecondary)
            Text(caption).font(.bugeye(.caption)).foregroundColor(BugeyeTheme.textSecondary).lineLimit(2)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(Space.s12)
        .background(BugeyeTheme.subtle, in: RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
    }

    static func thermalText(_ state: ProcessInfo.ThermalState) -> String {
        switch state {
        case .nominal: return "normal"
        case .fair: return "warm"
        case .serious: return "hot — iOS is throttling"
        case .critical: return "critical — heavy throttling"
        @unknown default: return "unknown"
        }
    }
}

struct Sparkline: View, Equatable {
    let label: String
    let values: [Double]
    let color: Color
    var zeroBased = false
    var minSpan = 10.0

    static let height: CGFloat = 64

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(label).font(.bugeye(.supporting)).foregroundColor(BugeyeTheme.textSecondary)
                Spacer()
                Text(String(format: "max %.0f", values.max() ?? 0))
                    .font(.bugeye(.supporting).monospacedDigit())
                    .foregroundColor(BugeyeTheme.textSecondary)
            }
            // One canvas, one path: the chart redraws without rebuilding a view per point.
            Canvas { context, size in
                guard values.count > 1, let low = values.min(), let high = values.max() else { return }
                let axis = ChartAxis.fit(low: low, high: high, zeroBased: zeroBased, minSpan: minSpan)
                let step = size.width / CGFloat(PerfMonitor.historyLength - 1)
                let offset = CGFloat(PerfMonitor.historyLength - values.count) * step
                var path = Path()
                for (index, value) in values.enumerated() {
                    let point = CGPoint(
                        x: offset + CGFloat(index) * step, y: size.height * (1 - CGFloat(axis.fraction(value))))
                    if index == 0 {
                        path.move(to: point)
                    } else {
                        path.addLine(to: point)
                    }
                }
                context.stroke(path, with: .color(color), lineWidth: 1.5)
            }
            .frame(height: Self.height)
            .background(BugeyeTheme.subtle.opacity(0.4))
            .clipShape(RoundedRectangle(cornerRadius: Radius.sm, style: .continuous))
        }
    }
}
