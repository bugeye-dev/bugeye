import SwiftUI

/// The one-line notice every store screen shows when its data cannot be saved this run
/// (`SpecFile.readOnlyReason`). Shows nothing when the store is writable.
struct ReadOnlyNotice: View {
    let reason: ReadOnlyReason?

    var body: some View {
        if let reason {
            Banner(text: reason.notice)
                .accessibilityIdentifier("bugeye.readOnlyNotice")
        }
    }
}
