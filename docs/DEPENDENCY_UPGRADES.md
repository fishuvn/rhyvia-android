# Dependency Pinning & Upgrade Procedure (`rhyvia-android`)

1. **Strict Pinning:** All plugins and libraries are pinned to exact versions in `gradle/libs.versions.toml` (no `+`, no `latest.release`). Gradle is pinned to `8.13` on JDK `21`.
2. **Prohibited Substitutions:**
   - Do **not** add `androidx.security:security-crypto` (deprecated; use DataStore + Tink).
   - Do **not** switch `org.maplibre.gl:android-sdk-opengl` to the Vulkan-default artifact without physical 32-bit `armeabi-v7a` hardware benchmarks.
   - Do **not** add bundled SQLite / SQLCipher `.so` libraries without an explicit ADR and 16 KB ELF audit.
3. **Upgrade Steps:**
   1. Bump one dependency family per PR in `gradle/libs.versions.toml`.
   2. Run `gradle ktlintCheck detekt lintDebug testDebugUnitTest assembleDebug`.
   3. Run `./scripts/check_elf_alignment.sh` on the built APK to verify no unexpected `.so` binaries entered and all 64-bit `.so` files maintain 16 KB `LOAD` alignment.
   4. Run R8 release dry-run (`assembleProdRelease` / `bundleProdRelease`) and verify `proguard-rules.pro`.
