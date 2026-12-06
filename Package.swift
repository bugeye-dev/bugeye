// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "Bugeye",
    platforms: [.iOS(.v16)],
    products: [
        .library(name: "Bugeye", targets: ["Bugeye"])
    ],
    dependencies: [
        .package(url: "https://github.com/pointfreeco/swift-snapshot-testing", exact: "1.19.7")
    ],
    targets: [
        .target(
            name: "Bugeye",
            path: "ios/Sources/Bugeye",
            resources: [.copy("Fonts")],
            linkerSettings: [.linkedLibrary("c++")]
        ),
        .testTarget(
            name: "BugeyeTests",
            dependencies: [
                "Bugeye",
                .product(name: "SnapshotTesting", package: "swift-snapshot-testing")
            ],
            path: "ios/Tests/BugeyeTests",
            exclude: ["Snapshots/__Snapshots__"]
        )
    ]
)
