---
name: add-dependency
description: Add or upgrade a library, Gradle plugin or model in this repository. Use before editing libs.versions.toml or adding a model file.
---

1. Check `docs/decisions/decision-log.md` and the bill of materials in `docs/architecture/07-performance-and-compatibility.md`: it may already be chosen, pinned or ruled out.
2. Read the newest stable version from Maven metadata, not from memory. Check its licence, its transitive tree and any native code. Non-commercial and AGPL licences are out. So is anything that needs the network.
3. A large tree, a native library, or an overlap with something we have needs a decision record first.
4. In one commit: the `gradle/libs.versions.toml` entry, the `THIRD_PARTY.md` row with the same version, the module's dependency, and the bill of materials if it lists the component.
5. Run `./gradlew build`. With native code, also run `python3 tools/check_16kb.py app/build/outputs/apk/**/*.apk`.

Kotlin, AGP and Gradle move together: check the Kotlin Gradle plugin's supported range before raising any one of them.
