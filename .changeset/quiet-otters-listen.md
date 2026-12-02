---
"posthog-kmp": minor
---

Upgrade the Android SDK to 4.2.0, the JVM core to 7.2.0, and the iOS SDK to 4.2.0. On Android and iOS, session replay now also masks all text or all images when your project's mobile replay masking setting turns them on, even if `maskAllTextInputs` or `maskAllImages` is `false` in your config. The project setting never turns masking off. On iOS, Compose Multiplatform screens are masked whole while either is on; tag the Compose view `ph-no-mask` to show it. Web is unchanged.
