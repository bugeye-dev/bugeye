import SwiftUI
import XCTest

@testable import Bugeye

/// The static states the motion work adds: where an animation ends up.
final class MotionSnapshotTests: SnapshotTestCase {
    func testCopied() {
        let view = VStack(alignment: .leading, spacing: Space.s16) {
            CopyButton(copied: true) {}
            CopyButton(label: "Copy JSON", kind: .outline, copied: true) {}
            CopyButton(copied: false) {}
            InfoCard(
                rows: [
                    InfoItem(label: "URL", value: "https://api.shopfront.example/v1/products"),
                    InfoItem(label: "Method", value: "GET")
                ],
                copiedLabel: "URL")
        }
        .padding(Space.gutter).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(BugeyeTheme.canvas)
        assertScreen(view, named: "copied", wrapped: false)
    }

    func testNewRowsPill() {
        let view = VStack {
            NewRowsPill(count: 3) {}
            Spacer()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity).background(BugeyeTheme.canvas)
        assertScreen(view, named: "newRowsPill", wrapped: false)
    }
}
