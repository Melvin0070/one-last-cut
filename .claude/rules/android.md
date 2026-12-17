---
paths:
  - "app/**"
  - "vision/**"
  - "ml/**"
  - "speech/**"
  - "orders/**"
---

# Android modules

- The specs are `docs/architecture/02-capture-and-measurement.md`, `03-cloth-reading-ai.md`, `06-data-model.md` and `docs/product/05-ux-spec.md`.
- `AppGraph` is the only place that names an implementation. Constructor injection, no DI framework.
- Compose: state goes down, events go up; collect flows with the lifecycle; every user-visible string is a resource, in English and Hindi.
- Camera and models run in short bursts and are released afterwards. No model runs on the preview stream; no wake locks or background work.
- Native libraries must be arm64-v8a and 16 KB aligned. After adding one, build the release APK and run `python3 tools/check_16kb.py` on it.
- AGP 9 has Kotlin built in: do not apply `org.jetbrains.kotlin.android`.
