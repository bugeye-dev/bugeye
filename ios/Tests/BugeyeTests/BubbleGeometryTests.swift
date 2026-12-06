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

    func testTheProjectionLooksTwoTenthsOfASecondAhead() {
        XCTAssertEqual(BubbleGeometry.projectedX(100, velocity: 500), 200)
    }

    func testTheHeightIsKeptAndClampedInsideTheSafeArea() {
        XCTAssertEqual(
            BubbleGeometry.landing(from: CGPoint(x: 300, y: 500), velocity: CGPoint(x: 0, y: -2000), in: bounds).y, 500)
        XCTAssertEqual(BubbleGeometry.landing(from: CGPoint(x: 300, y: 5), in: bounds).y, 86)
        XCTAssertEqual(BubbleGeometry.landing(from: CGPoint(x: 300, y: 799), in: bounds).y, 730)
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
