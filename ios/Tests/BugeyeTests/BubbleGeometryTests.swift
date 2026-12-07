import XCTest

@testable import Bugeye

final class BubbleGeometryTests: XCTestCase {
    private let bounds = CGRect(x: 0, y: 0, width: 400, height: 800)

    func testAReleaseWithoutVelocityLandsOnTheNearerSide() {
        XCTAssertEqual(BubbleGeometry.landing(from: CGPoint(x: 150, y: 400), in: bounds).x, 34)
        XCTAssertEqual(BubbleGeometry.landing(from: CGPoint(x: 250, y: 400), in: bounds).x, 366)
    }

    func testAFlingTowardTheLeftWallGoesLeftEvenFromTheRightOfCentre() {
        let landing = BubbleGeometry.landing(
            from: CGPoint(x: 230, y: 400), velocity: CGPoint(x: -900, y: 0), in: bounds)
        XCTAssertEqual(landing.x, 34)
    }

    func testAFlingTowardTheRightWallGoesRightEvenFromTheLeftOfCentre() {
        let landing = BubbleGeometry.landing(from: CGPoint(x: 170, y: 400), velocity: CGPoint(x: 900, y: 0), in: bounds)
        XCTAssertEqual(landing.x, 366)
    }

    func testInLandscapeItRestsClearOfTheIslandSide() {
        let wide = CGRect(x: 0, y: 0, width: 874, height: 402)
        let insets = UIEdgeInsets(top: 0, left: 62, bottom: 21, right: 62)
        XCTAssertEqual(BubbleGeometry.landing(from: CGPoint(x: 100, y: 200), in: wide, safeArea: insets).x, 96)
        XCTAssertEqual(BubbleGeometry.landing(from: CGPoint(x: 800, y: 200), in: wide, safeArea: insets).x, 778)
        XCTAssertEqual(
            BubbleGeometry.landing(from: CGPoint(x: 800, y: 390), in: wide, safeArea: insets).y, 402 - 26 - 44)
    }

    func testTheProjectionLooksTwoTenthsOfASecondAhead() {
        XCTAssertEqual(BubbleGeometry.projected(100, velocity: 500), 200)
    }

    func testTheHeightIsKeptAndClampedInsideTheSafeArea() {
        XCTAssertEqual(BubbleGeometry.landing(from: CGPoint(x: 300, y: 500), in: bounds).y, 500)
        XCTAssertEqual(BubbleGeometry.landing(from: CGPoint(x: 300, y: 5), in: bounds).y, 86)
        XCTAssertEqual(BubbleGeometry.landing(from: CGPoint(x: 300, y: 799), in: bounds).y, 730)
    }

    func testAVerticalFlingCarriesTheHeightTwoTenthsOfASecondAhead() {
        let up = BubbleGeometry.landing(from: CGPoint(x: 300, y: 500), velocity: CGPoint(x: 0, y: -1000), in: bounds)
        XCTAssertEqual(up.y, 300)
        let down = BubbleGeometry.landing(from: CGPoint(x: 60, y: 300), velocity: CGPoint(x: 0, y: 1500), in: bounds)
        XCTAssertEqual(down, CGPoint(x: 34, y: 600))
    }

    func testAVerticalFlingStopsShortOfTheIslandAndTheHomeIndicator() {
        let insets = UIEdgeInsets(top: 59, left: 0, bottom: 34, right: 0)
        let up = BubbleGeometry.landing(
            from: CGPoint(x: 300, y: 200), velocity: CGPoint(x: 0, y: -4000), in: bounds, safeArea: insets)
        XCTAssertEqual(up.y, 26 + 60)
        let down = BubbleGeometry.landing(
            from: CGPoint(x: 300, y: 600), velocity: CGPoint(x: 0, y: 4000), in: bounds, safeArea: insets)
        XCTAssertEqual(down.y, 800 - 26 - 44)
        let tall = UIEdgeInsets(top: 80, left: 0, bottom: 60, right: 0)
        XCTAssertEqual(
            BubbleGeometry.landing(
                from: CGPoint(x: 300, y: 200), velocity: CGPoint(x: 0, y: -4000), in: bounds, safeArea: tall
            ).y, 26 + 80)
        XCTAssertEqual(
            BubbleGeometry.landing(
                from: CGPoint(x: 300, y: 600), velocity: CGPoint(x: 0, y: 4000), in: bounds, safeArea: tall
            ).y, 800 - 26 - 60)
    }

    func testVelocityComesFromTheLastTenthOfASecond() {
        var tracker = VelocityTracker()
        tracker.add(CGPoint(x: 0, y: 0), at: 0)
        tracker.add(CGPoint(x: 100, y: 0), at: 0.4)
        tracker.add(CGPoint(x: 110, y: 0), at: 0.55)
        tracker.add(CGPoint(x: 130, y: 0), at: 0.6)
        XCTAssertEqual(tracker.velocity(at: 0.6).x, 400, accuracy: 0.001)
    }

    func testAPauseBeforeLiftingIsNoFling() {
        var tracker = VelocityTracker()
        tracker.add(CGPoint(x: 0, y: 0), at: 0)
        tracker.add(CGPoint(x: 100, y: 0), at: 0.05)
        XCTAssertEqual(tracker.velocity(at: 0.4), .zero)
    }
}

final class PanelMotionTests: XCTestCase {
    func testScalingAboutTheBubbleLeavesTheBubbleWhereItIs() {
        let size = CGSize(width: 400, height: 800)
        let bubble = CGPoint(x: 366, y: 300)
        let transform = PanelMotion.scale(0.3, about: bubble, in: size)
        let centre = CGPoint(x: 200, y: 400)
        // A point at the bubble, measured from the view's centre, is a fixed point of the scale.
        let relative = CGPoint(x: bubble.x - centre.x, y: bubble.y - centre.y)
        let moved = relative.applying(transform)
        XCTAssertEqual(moved.x, relative.x, accuracy: 0.001)
        XCTAssertEqual(moved.y, relative.y, accuracy: 0.001)
        XCTAssertEqual(CGPoint.zero.applying(transform).x, relative.x * 0.7, accuracy: 0.001)
    }

    func testReducedMotionDoesNotMoveThePanel() {
        let hidden = PanelMotion.hidden(
            origin: CGPoint(x: 10, y: 10), in: CGSize(width: 100, height: 100), reduceMotion: true)
        XCTAssertEqual(hidden, .identity)
    }

    func testNoBubbleMeansASmallRise() {
        let hidden = PanelMotion.hidden(origin: nil, in: CGSize(width: 100, height: 100), reduceMotion: false)
        XCTAssertEqual(hidden.ty, PanelMotion.rise)
    }
}

final class BubblePeekTests: XCTestCase {
    private func card(rows: Int, size: UIContentSizeCategory = .large) -> PeekCardView {
        let failures = (0..<rows).map {
            BugeyeFailure(source: .call(UUID()), timestamp: Date(), code: "500", line: "POST /v1/orders/\($0)")
        }
        return PeekCardView(failures: failures, traits: UITraitCollection(preferredContentSizeCategory: size))
    }

    func testSlidingOntoARowSelectsIt() {
        let card = card(rows: 3)
        XCTAssertNil(card.row(at: CGPoint(x: 100, y: 2)))
        XCTAssertEqual(card.row(at: CGPoint(x: 100, y: 6 + 5)), 0)
        XCTAssertEqual(card.row(at: CGPoint(x: 100, y: 6 + 48 + 1)), 1)
        XCTAssertEqual(card.row(at: CGPoint(x: 100, y: 6 + 143)), 2)
        XCTAssertNil(card.row(at: CGPoint(x: 100, y: 6 + 145)))
    }

    func testLiftingOffTheCardSelectsNothing() {
        let card = card(rows: 3)
        XCTAssertNil(card.row(at: CGPoint(x: -4, y: 20)))
        XCTAssertNil(card.row(at: CGPoint(x: PeekCardView.width + 1, y: 20)))
    }

    func testAtTheLargestTextSizesThePeekWidensAndItsRowsGrow() {
        let regular = card(rows: 3)
        XCTAssertEqual(regular.bounds.size, CGSize(width: PeekCardView.width, height: 156))
        let large = PeekCardView(
            failures: [BugeyeFailure(source: .call(UUID()), timestamp: Date(), code: "500", line: "POST /v1/checkout")],
            traits: UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge), maxWidth: 320)
        XCTAssertEqual(large.bounds.width, 320)
        XCTAssertGreaterThan(large.bounds.height, 2 * PeekCardView.rowHeight, "the line wraps instead of truncating")
        XCTAssertEqual(large.row(at: CGPoint(x: 100, y: large.bounds.height - 10)), 0)
    }

    func testAWrappedLineBreaksBetweenWords() {
        XCTAssertEqual(
            PeekCardView.breakable("Crash: IllegalStateException"), "Crash: Illegal\u{200B}State\u{200B}Exception")
        XCTAssertEqual(PeekCardView.breakable("ERR GET /v1/app.json"), "ERR GET /v1/app.\u{200B}json")
    }

    func testTheEmptyNoteIsNotARow() {
        XCTAssertNil(PeekCardView(failures: []).row(at: CGPoint(x: 100, y: 20)))
    }

    func testTheTargetWaitsThreeHundredMilliseconds() {
        XCTAssertFalse(HideDrag.targetVisible(draggedFor: 0.29))
        XCTAssertTrue(HideDrag.targetVisible(draggedFor: 0.3))
    }

    func testTheBubbleSnapsWithinSixtyFourPointsAndLetsGoOutsideThem() {
        var drag = HideDrag()
        let target = CGPoint(x: 200, y: 700)
        XCTAssertEqual(drag.move(bubble: CGPoint(x: 200, y: 600), target: target), .none)
        XCTAssertEqual(drag.move(bubble: CGPoint(x: 200, y: 640), target: target), .snapped)
        XCTAssertTrue(drag.snapped)
        XCTAssertEqual(drag.move(bubble: CGPoint(x: 210, y: 650), target: target), .none)
        XCTAssertEqual(drag.move(bubble: CGPoint(x: 200, y: 600), target: target), .released)
        XCTAssertFalse(drag.snapped)
    }

    func testAHeldBubbleCoversTheTarget() {
        XCTAssertGreaterThan(FloatingBubble.windowLevel, BubbleOverlays.level)
        let bubble = BubbleView(accent: .white, badgeText: nil)
        bubble.isCarried = true
        XCTAssertEqual(bubble.backgroundColor?.cgColor.alpha, 1)
        bubble.isCarried = false
        XCTAssertLessThan(bubble.backgroundColor?.cgColor.alpha ?? 1, 1)
    }

    func testTheTargetSitsAtTheBottomCentre() {
        let center = HideDrag.targetCenter(in: CGRect(x: 0, y: 0, width: 400, height: 800))
        XCTAssertEqual(center, CGPoint(x: 200, y: 712))
    }
}
