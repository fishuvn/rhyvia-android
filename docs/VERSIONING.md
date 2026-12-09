# RHYVIA Android Versioning Policy (`M7.9`)

## Current Pre-Release Version

- **`versionCode`**: `1` (monotonic positive integer required by Google Play; increment by `+1` for every internal/closed/open/production AAB upload, never decrement).
- **`versionName`**: `0.1.0-rc.1` (replaces the stale `0.1.0-m1` milestone scaffold label).

## Rationale

- `0.1.0-rc.1` explicitly signals a **pre-release candidate** aligned with M0-M7.9 feature completion while intentionally **not** claiming a production `1.0.0` public launch.
- Subsequent pre-release candidates increment `-rc.2`, `-rc.3`, etc., alongside monotonic `versionCode` increments (`2`, `3`, ...).
- `1.0.0` is reserved exclusively for separately approved Gate E production store submission after physical-device QA, signing, legal finalization, and push provisioning pass.

## Environment Flavor Separation

| Flavor | `applicationId` | `RHYVIA_WEB_ORIGIN` | `OAUTH_CALLBACK_SCHEME` | `appLinksHost` |
| :--- | :--- | :--- | :--- | :--- |
| `dev` | `app.rhyvia.android.debug` | `http://10.0.2.2:3000` | `rhyvia-dev` | `rhyvia-staging.vercel.app` |
| `staging` | `app.rhyvia.android.staging` | `https://rhyvia-staging.vercel.app` | `rhyvia-staging` | `rhyvia-staging.vercel.app` |
| `prod` | `app.rhyvia.android` | `https://rhyvia.fishu.io.vn` | `rhyvia` | `rhyvia.fishu.io.vn` |
