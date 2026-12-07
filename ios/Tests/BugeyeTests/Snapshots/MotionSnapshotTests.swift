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

    func testPeekOpen() {
        let failures = [
            BugeyeFailure(source: .call(UUID()), timestamp: SnapshotFixtures.base, code: "500", line: "POST /cart"),
            BugeyeFailure(
                source: .crash(UUID()), timestamp: SnapshotFixtures.base, code: nil,
                line: "Crash: IllegalStateException"),
            BugeyeFailure(
                source: .crash(UUID()), timestamp: SnapshotFixtures.base, code: nil, line: "Freeze", freeze: true)
        ]
        let filled = PeekCardView(failures: failures)
        filled.highlight(1)
        let view = VStack(spacing: Space.s24) {
            Hosted(view: filled)
            Hosted(view: PeekCardView(failures: []))
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity).background(BugeyeTheme.canvas)
        assertScreen(view, named: "peekOpen", wrapped: false, styles: [.light, .dark])
    }

    func testHideTarget() {
        let resting = HideTargetView(frame: .zero)
        let snapped = HideTargetView(frame: .zero)
        snapped.setSnapped(true, animated: false)
        let view = HStack(spacing: Space.s32) {
            Hosted(view: resting)
            Hosted(view: snapped)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity).background(Color(white: 0.85))
        assertScreen(view, named: "hideTarget", wrapped: false)
    }
}

/// A UIKit view placed in SwiftUI at its own size.
struct Hosted: UIViewRepresentable {
    let view: UIView

    func makeUIView(context: Context) -> UIView {
        let box = UIView()
        let size = view.bounds.size
        box.frame = CGRect(x: 0, y: 0, width: size.width + 20, height: size.height + 20)
        box.addSubview(view)
        view.center = CGPoint(x: box.bounds.midX, y: box.bounds.midY)
        return box
    }

    func updateUIView(_ uiView: UIView, context: Context) {}

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UIView, context: Context) -> CGSize? {
        CGSize(width: view.bounds.width + 20, height: view.bounds.height + 20)
    }
}
