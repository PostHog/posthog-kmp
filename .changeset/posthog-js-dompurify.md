---
"posthog-kmp": patch
---

Update the PostHog JavaScript SDK to 1.458.4 for JS and Wasm targets. Its bundled surveys and product tours code now uses DOMPurify 3.5.0, which fixes CVE-2026-144292 and CVE-2026-140391.

This version fetches remote configuration from the PostHog assets host with a network request instead of a script. If you use a Content Security Policy and don't route PostHog through a reverse proxy, add your region's assets host (`https://us-assets.i.posthog.com` or `https://eu-assets.i.posthog.com`) to `connect-src`. Otherwise remote configuration fails to load and session recording, surveys, and autocapture fall back to default settings.
