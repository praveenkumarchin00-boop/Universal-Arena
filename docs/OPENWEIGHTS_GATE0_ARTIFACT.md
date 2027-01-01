# OpenWeights Gate 0 — upstream CI artifact verification

Date checked: 2027-01-02

## Pinned upstream source

- Repository: https://github.com/ExperimentalMachines/openweights
- Branch: `main`
- Commit: `b545334168046a6dfbdccc47e2b843b1ac3ea91e`
- Commit date: 2026-12-28
- This is the same source snapshot used by the OpenWeights adoption audit.

## CI evidence

- Workflow: `.github/workflows/ci.yml`
- Run: https://github.com/ExperimentalMachines/openweights/actions/runs/52376663768
- Run ID: `52376663768`
- Conclusion: `success`
- Job: `build`, conclusion `success`
- Verified completed steps: ktlint/detekt lint, unit tests, Python tests, native host tests, and `:app:assembleDebug`.
- The run's `head_sha` exactly matches the pinned source commit above.

## Retrieved debug APK

- Artifact name: `openweights-debug`
- Artifact ID: `18085471421`
- Artifact workflow run: `52376663768`
- Archive: `openweights-debug-775.zip`
- Extracted APK: `app-debug.apk`
- APK size: 118,315,016 bytes (about 113 MiB)
- SHA-256: `fd28eafd49ae5b0dac5ba668206be81b7a504918386073c843866011662254cf`

The artifact archive was downloaded and inspected. It contains the debug APK. A separate release artifact was also retrieved; it contains an Android App Bundle (`app-release.aab`), not a directly installable APK.

## What this proves

- Upstream CI successfully built the debug APK from the exact audited commit.
- The APK artifact is retrievable and has been extracted into the current working environment.
- This avoids needing to build the unmodified upstream app locally just to obtain a first install candidate.

## What this does not prove

- The APK has not been installed or launched on the user's iQOO Neo 10R.
- Runtime compatibility, inference performance, thermal behaviour, and model loading remain unverified on the physical device.
- The APK is the unmodified upstream OpenWeights app. It does not yet contain Universal-Arena integration.
- The SHA-256 above is a locally calculated file hash; it is not a publisher-provided signature verification.
- The debug APK should be treated as a test build, not a production release.

## Next gate

Install and smoke-test this exact APK on the target phone. Record installation result, launch result, model import/download, one inference, model unload/switch, and background/foreground behaviour. Only after that should the OpenWeights source be adopted into the user's repository and Universal-Arena integration begin.
