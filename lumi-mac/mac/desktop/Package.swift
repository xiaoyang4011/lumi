// swift-tools-version: 5.9
import PackageDescription
let package = Package(name: "LumiHost", platforms: [.macOS(.v14)],
    targets: [.executableTarget(name: "LumiHost"),
              .testTarget(name: "LumiHostTests", dependencies: ["LumiHost"])])
