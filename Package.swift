// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "Bugeye",
    platforms: [.iOS(.v15)],
    products: [
        .library(name: "Bugeye", targets: ["Bugeye"])
    ],
    targets: [
        .target(
            name: "Bugeye",
            path: "ios/Sources/Bugeye",
            resources: [.copy("Fonts")]
        ),
        .testTarget(name: "BugeyeTests", dependencies: ["Bugeye"], path: "ios/Tests/BugeyeTests")
    ]
)
