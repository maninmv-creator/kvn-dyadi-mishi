// swift-tools-version: 6.0
import PackageDescription

// Source snapshot: dima-u/SwiftyXrayKit 2.0.0, commit
// 3c5405521ae547de110f6ea65df00b1c05f6a0bc (Apache-2.0).
// Compile the unmodified wrapper in Swift 5 compatibility mode: the upstream
// Swift 6 manifest currently rejects its PacketTunnelFlow thread captures.
let package = Package(
    name: "SwiftyXrayKit",
    platforms: [.iOS(.v15), .macOS(.v13)],
    products: [.library(name: "SwiftyXrayKit", targets: ["SwiftyXrayKit"])],
    targets: [
        .binaryTarget(
            name: "LibXray",
            url: "https://github.com/dima-u/libXray-apple/releases/download/v26.3.27-ios/LibXray.xcframework.zip",
            checksum: "3a0f43e908e8acaa84b17467614cded31d12cc1918a4f89eb928caecfd8b2b09"
        ),
        .target(name: "SwiftyXrayKit", dependencies: ["LibXray"], path: "Sources/SwiftyXrayKit", linkerSettings: [.linkedLibrary("resolv")])
    ],
    swiftLanguageModes: [.v5]
)
