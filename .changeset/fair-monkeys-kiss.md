---
"posthog-kmp": patch
---

Upgrade the Android SDK to 4.7.1 and the JVM core to 7.7.2. On Android, session replay now holds at most 16 MB of captured network bodies waiting to be written to disk, and drops new network records with bodies past that. When `maskAllTextInputs` is `false`, it also masks more sensitive text fields, such as email, phone, name and address inputs, unless they are tagged `ph-no-mask`. Compose text fields are unchanged.
