Source: https://github.com/dima-u/SwiftyXrayKit
Version: 2.0.0
Commit: 3c5405521ae547de110f6ea65df00b1c05f6a0bc
License: Apache-2.0 (LICENSE included).

Sources are preserved unchanged. The package manifest retains the pinned
LibXray binary URL and checksum and selects Swift 5 compatibility mode.
Upstream's Swift 6 mode fails to compile NEPacketTunnelFlow/thread captures
with the Xcode 16.4 SDK used by the macOS CI runner.

The underlying component is an Apple-specific fork of Xray-core v26.3.27.
It must be tested on physical devices for routing, DNS, reconnection and
Network Extension memory limits before distribution. Passing compilation
alone does not establish runtime correctness or thread safety.
