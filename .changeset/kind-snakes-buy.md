---
"posthog-kmp": minor
---

Add `captureNetworkHeaders`, `captureNetworkBodies`, and `maskCapturedNetworkRequest` (with `CapturedNetworkRequest`) to `SessionReplayConfig` across Android, iOS, JS, and Wasm, and fix JS and Wasm session replay to map `captureNetworkTelemetry` to `capture_performance.network_timing`.
