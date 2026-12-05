// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "Bugeye",
    platforms: [.iOS(.v15)],
    products: [
        .library(name: "Bugeye", targets: ["Bugeye"])
    ],
    targets: [
        .target(name: "Bugeye", path: "Sources/Bugeye"),
        .testTarget(name: "BugeyeTests", dependencies: ["Bugeye"], path: "Tests/BugeyeTests")
    ]
)
