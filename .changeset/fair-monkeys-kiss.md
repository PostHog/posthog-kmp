---
"posthog-kmp": patch
---

Upgrade the Android SDK to 4.7.1 and the JVM core to 7.7.2. On Android, session replay now limits captured network bodies waiting to be written to disk to 16 MB: past it, new network records with bodies are dropped whole. When `maskAllTextInputs` is `false`, Android session replay now also masks email, phone, person name, postal address and URI inputs, and text fields whose `autofillHints` (Android 8.0 and later) mark a password, card detail, one-time code, username, email, phone, name, address or birth date. An explicit `ph-no-mask` still unmasks them. Jetpack Compose text fields are unchanged.
