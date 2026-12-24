// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "BudsApp",
    defaultLocalization: "en",
    platforms: [.macOS(.v14)],
    targets: [
        .executableTarget(
            name: "BudsApp",
            path: "Sources",
            // build.sh and the Xcode project put these in the app bundle.
            // SwiftPM refuses an Info.plist inside a resource bundle, and an
            // asset catalog needs Xcode's actool, which a machine with only
            // the Command Line Tools doesn't have.
            exclude: ["Resources/Info.plist", "Resources/Assets.xcassets"],
            resources: [.process("Resources")]
        ),
        .testTarget(
            name: "BudsAppTests",
            dependencies: ["BudsApp"],
            path: "Tests/BudsAppTests"
        )
    ]
)
