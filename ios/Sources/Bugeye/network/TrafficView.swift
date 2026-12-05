import SwiftUI

struct TrafficView: View {
    private enum Tab: Hashable { case all, duplicates }

    @State private var tab = Tab.all

    var body: some View {
        VStack(spacing: 0) {
            SwiftUI.Picker("View", selection: $tab) {
                Text("All Calls").tag(Tab.all)
                Text("Duplicates").tag(Tab.duplicates)
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            .padding(.vertical, 8)

            switch tab {
            case .all: TrafficListView()
            case .duplicates: RepeatCallsView()
            }
        }
        .bugeyeScreen(title: "Network")
    }
}

// MARK: - Shared detail presentation

/// The detail is presented as a cover rather than pushed with a NavigationLink. Traffic keeps
/// arriving while the tools are open, so lists rebuild constantly, and a rebuilt row tears down
/// the active NavigationLink — which pops you back to the list mid-inspection.
struct SelectedExchange: Identifiable {
    let id: UUID
}

extension View {
    func exchangeDetail(_ selection: Binding<SelectedExchange?>) -> some View {
        fullScreenCover(item: selection) { selected in
            CoverNavigation(onBack: { selection.wrappedValue = nil }, content: {
                ExchangeDetailView(transactionId: selected.id)
            })
        }
    }
}
