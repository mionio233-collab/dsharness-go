// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "DSHarnessCore",
    platforms: [
        .iOS(.v18),
        .macOS(.v15),
    ],
    products: [
        .library(
            name: "DSHarnessCore",
            targets: ["DSHarnessCore"]
        ),
    ],
    targets: [
        .target(
            name: "DSHarnessCore",
            path: "Sources/DSHarnessCore"
        ),
        .testTarget(
            name: "DSHarnessCoreTests",
            dependencies: ["DSHarnessCore"],
            path: "Tests/DSHarnessCoreTests"
        ),
    ]
)
