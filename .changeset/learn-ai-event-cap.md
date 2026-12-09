---
"posthog-kmp": minor
---

`captureAiMaxEventBytes` now sets the largest AI event the app wants to send, counted over the event's properties, and PostHog may lower it for your project. The rest of the event may add up to 64 KiB. Until the SDK hears from PostHog, the option applies as set. After that, the SDK uses the lower of the option and the project's limit, so a larger value only helps projects PostHog has granted a larger limit. An event over the limit loses its content properties instead of being dropped, and one still over the limit without them is dropped. Android, JVM, iOS and macOS only.
