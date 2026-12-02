---
"posthog-kmp": patch
---

- Serialize a `Set`, and any other non-list collection, in event properties as a JSON array on the JS, Wasm and Apple targets. Wasm sent it as `"[a, b]"`, Apple handed posthog-ios an `NSSet` that it dropped, and JS left its members unconverted.
- Send a `Long` property value on the JS target as a number. It reached PostHog as `{"low_1":…,"high_1":…}`.
