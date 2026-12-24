---
"posthog-kmp": minor
---

Add `captureNetworkHeaders`, `captureNetworkBodies`, and `maskCapturedNetworkRequest` (with `CapturedNetworkRequest`, including `timestamp`, `duration`, and `transferSize`) to `SessionReplayConfig` across Android, iOS, JS, and Wasm, expose `PostHogOkHttpInterceptor` on Android bound to the KMP SDK instance, and forward `captureNetworkTelemetry`, `captureNetworkHeaders`, and `captureNetworkBodies` on JS and Wasm only when explicitly set so project settings stay in control by default (with `captureNetworkTelemetry = false` also setting `recordHeaders` and `recordBody` to `false` so network capture turns off completely).
