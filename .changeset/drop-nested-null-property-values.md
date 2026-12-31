---
"posthog-kmp": patch
---

Drop null property values inside nested objects too, so every target sends the same event shape. Collections keep their null elements at their original positions, and an object left empty stays an empty object
