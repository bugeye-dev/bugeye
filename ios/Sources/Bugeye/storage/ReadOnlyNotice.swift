import SwiftUI

struct ReadOnlyNotice: View {
    let reason: ReadOnlyReason?

    var body: some View {
        if let reason {
            Banner(text: reason.notice)
                .accessibilityIdentifier("bugeye.readOnlyNotice")
        }
    }
}
