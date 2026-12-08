# Upstream provenance and local changes

## Upstream source

- Repository: https://github.com/milind-soni/OpenMausBot
- Default branch: `main`
- Checkout commit: `610f4b3c9cdaf7dbff82db8554b7993ccdf909aa`
  (2026-12-02, “Merge pull request #8342 from milind-soni/fix/team-signin-rotating-tokens”)
- Working branch in this checkout: `local/integration`
- Licence: Apache License 2.0 (`LICENSE`, `NOTICE`, `LICENSING.md`)
- Checkout style: a depth-1 clone of `main`, plus a depth-1 fetch of
  `android-release/v1.5.0`. This was required by the repository's large
  history/binary assets and the available disk. The working tree is complete for
  both branches, no Git submodules are declared, and the remote branch heads
  were inspected with `git ls-remote`; the full history of every upstream branch
  was not fetched. The local branch has two commits (upstream base plus the
  integration commit).

## Android companion source

The Android application is **not present on `main`**. It lives on the upstream
`android-release/v1.5.0` branch. To make the desktop/server/mobile system
complete, this checkout imported:

- Branch: `android-release/v1.5.0`
- Commit: `16ad4080f20fcd2fb310e27d527ce0f6a36e3724`
  (2026-09-27)
- Imported paths:
  - `android/` — all 328 files: Gradle project, `:core` Kotlin protocol,
    `:app` Compose UI, Play Store assets, README, tests.
  - `ios/Tests/CompanionCoreTests/Fixtures/` — 16 JSON fixtures. The Android
    `:core` test source set reads them from `../ios/Tests/CompanionCoreTests/Fixtures`
    (`android/core/build.gradle.kts`). No iOS application source was imported.

The imported files are upstream work, not a reimplementation. Their copyright
and Apache-2.0 terms are the repository's root `LICENSE` and `NOTICE`; the
Android branch has no separate licence file. Do not remove upstream
attribution.

The phone apps are documented upstream as a separate repository in some
documents, while Android release builds are published from these branches. This
checkout pins the release branch because it contains the source that builds the
published APK. A future protocol change on `main` must be reconciled with the
Android `:core` port deliberately; do not assume the branches move together.

## Local additions (no upstream behavior replaced)

Only these local additions were made on `local/integration`:

- `android/` (upstream branch import, see above)
- `ios/Tests/CompanionCoreTests/Fixtures/` (upstream branch import)
- `LOCAL_SETUP.md`
- `.env.local.example`
- `docs/local-verification/README.md`
- `docs/local-verification/ARCHITECTURE.md`
- `docs/local-verification/TEST_REPORT.md`
- `docs/local-verification/UPSTREAM.md` (this file)
- `docs/local-verification/assets/` (verification screenshots)
- `scripts/local-pair-android.ps1` (USB/ADB pairing helper; wraps tested commands)
- One link to `LOCAL_SETUP.md` in the root `README.md`

No Seeds server, desktop, companion, relay, connector, or Android
application logic was rewritten to make the build pass. The only test result
that was not made green is the Windows scoped-IPv6 test described in the test
report; the upstream test was left intact.

## Licence and enterprise boundary

- `enterprise/` is source-available under a separate licence
  (`enterprise/LICENSE`), not Apache 2.0. It is present in the upstream
  checkout but was **not used, modified, or depended on**. The server boots the
  open-source edition without a licence; the packaged-server smoke test confirms
  the OSS behavior.
- Third-party components retain their own licences and notices under
  `third_party/`, `NOTICE`, and the packaged `licenses/` resources. No
  third-party notice was removed.
- Seeds and Seeds are trademarks of Supamaus Software Private Limited.
  This checkout does not claim trademark rights or rename the product.
- No secrets, pairing tokens, device tokens, keystores, or user data are
  committed. Verification data and logs live outside the repository under the
  local test folder.

## Build outputs

Build output is generated and ignored by Git:

- `dist/` — production UI (`pnpm build`)
- `dist-server/` — compiled harness (`pnpm build:server`)
- `dist-companion/` — compiled sidecar (`pnpm build:companion`)
- `dist-native/cua-win32-x64/` — staged CUA runtime (`pnpm build:cua:win`)
- `android/**/build/` — APKs and test reports (Gradle `.gitignore`)

The tested APK was built from this tree at
`android/app/build/outputs/apk/debug/app-debug.apk` and installed on a physical
Android device. Release signing material is maintainer-owned and was not
created or committed.
