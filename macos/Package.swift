// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "TimeEconomy",
    platforms: [.macOS(.v14)],
    products: [
        .library(name: "TimeEconomyKit", targets: ["TimeEconomyKit"]),
        .executable(name: "TimeEconomy", targets: ["TimeEconomy"]),
    ],
    targets: [
        // Economy rules (a port of android/core), local store and Supabase sync. No UI.
        .target(name: "TimeEconomyKit"),
        // Menu bar app.
        .executableTarget(name: "TimeEconomy", dependencies: ["TimeEconomyKit"]),
        .testTarget(name: "TimeEconomyKitTests", dependencies: ["TimeEconomyKit"]),
    ]
)
