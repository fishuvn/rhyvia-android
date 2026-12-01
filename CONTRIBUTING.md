# Contributing to RHYVIA Android (`rhyvia-android`)

Thank you for contributing to RHYVIA Android.

## 1. License & DCO Sign-Off
- Contributions to this repository are licensed under **Apache-2.0** (see [LICENSE](./LICENSE) and [NOTICE](./NOTICE)).
- Contributors retain copyright to their own original work and grant the inbound license defined by **Apache-2.0 Section 5**.
- Every commit must include a Developer Certificate of Origin sign-off (`git commit -s`, see [DCO.md](./DCO.md)).

## 2. Scope & Security Rules
- Never commit signing keystores (`*.jks`, `*.keystore`), `google-services.json`, API secrets, or `service_role` tokens.
- Never add `androidx.security:security-crypto` (deprecated), `ACCESS_BACKGROUND_LOCATION`, or unaudited native `.so` binaries.
- Follow [TRADEMARKS.md](./TRADEMARKS.md) and [docs/DEPENDENCY_UPGRADES.md](./docs/DEPENDENCY_UPGRADES.md).

## 3. Verification Before Opening a PR
```bash
gradle ktlintCheck detekt :app:lintDevDebug testDevDebugUnitTest testDebugUnitTest :app:assembleDevDebug
./scripts/check_elf_alignment.sh app/build/outputs/apk/dev/debug/app-dev-debug.apk --debug
```
