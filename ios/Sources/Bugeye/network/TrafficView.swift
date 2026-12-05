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

// A cover, not a NavigationLink, because live traffic rebuilds rows and pops a pushed detail.
struct SelectedExchange: Identifiable {
    let id: UUID
}

extension View {
    func exchangeDetail(_ selection: Binding<SelectedExchange?>) -> some View {
        fullScreenCover(item: selection) { selected in
            CoverNavigation(
                onBack: { selection.wrappedValue = nil },
                content: {
                    ExchangeDetailView(transactionId: selected.id)
                })
        }
    }
}
