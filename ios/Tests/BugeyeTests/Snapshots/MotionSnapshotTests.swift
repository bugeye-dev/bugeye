import SwiftUI
import UIKit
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

    func testBubbleWithFailures() {
        let resting = BubbleView(accent: UIColor(BugeyeTheme.accent), badgeText: "DEV")
        let failing = BubbleView(accent: UIColor(BugeyeTheme.accent), badgeText: "DEV")
        failing.showFailures(3, animated: false)
        let many = BubbleView(accent: UIColor(BugeyeTheme.accent), badgeText: "DEV")
        many.showFailures(12, animated: false)
        let view = HStack(spacing: 40) {
            Hosted(view: resting)
            Hosted(view: failing)
            Hosted(view: many)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity).background(Color(white: 0.85))
        assertScreen(view, named: "bubbleFailures", wrapped: false)
    }
}

/// A UIKit view placed in SwiftUI at its own size.
struct Hosted: UIViewRepresentable {
    let view: UIView

    func makeUIView(context: Context) -> UIView {
        let box = UIView()
        box.addSubview(view)
        box.frame = CGRect(x: 0, y: 0, width: 68, height: 68)
        view.center = CGPoint(x: 34, y: 34)
        return box
    }

    func updateUIView(_ uiView: UIView, context: Context) {}
    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UIView, context: Context) -> CGSize? {
        CGSize(width: 68, height: 68)
    }
}
