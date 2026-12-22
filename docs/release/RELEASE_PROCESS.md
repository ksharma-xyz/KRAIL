# KRAIL Release Process

## Overview

```
main (versionName = 1.19.0)
  │
  │  ← development happens here
  │
  ├─ Cut Release Branch ──► prod/1.19.0 ──[fix]──[fix]
  │         │                    │            │      │
  │  main bumped to 1.20.0    RC1 tag      RC2 tag  RC3 tag
  │                               │            │      │
  │                           GP Internal  GP Internal  GP Internal
  │                           TF build     TF build     TF build
  │
  │                          (happy with RC3? publish the draft release)
  │
  │  ◄── Every RC refreshes a draft GitHub Release for v1.19.0.
  │      Publish it in the GitHub UI → creates the v1.19.0 tag + goes public.
  │
  │  Manual promotion:
  │    Android → promote in Google Play Console
  │    iOS     → submit in App Store Connect
  │
main (versionName = 1.20.0)   ← already bumped when branch was cut
```

Both **Android** and **iOS** are fully automated on every push to `prod/**`.

**Key principle**: `main` always carries the *next* version. `versionName` is bumped
automatically on `main` right when the release branch is cut — you never bump it manually.

---

## Workflows at a Glance

| Workflow file | UI name | Trigger | What it does |
|---|---|---|---|
| `build.yml` | Krail App CI | Push to `main`, PRs | Quality gate + debug/release build + Firebase |
| `release-1-cut.yml` | 1. Cut Release Branch | Manual | Creates `prod/{version}` branch + bumps `main` to next version |
| `release-2-deploy-rc.yml` | 2. Deploy RC | Auto on `prod/**` push | Android RC tag + Google Play Internal + iOS TestFlight + refreshes the draft GitHub Release |
| `create-github-release.yml` | Create GitHub Release | Manual fallback only | (Re)creates a draft GitHub Release for a given tag |
| `distribute-testflight.yml` | Distribute TestFlight | Auto (called by release-2) or Manual | iOS build + TestFlight upload |

---

## Step-by-Step: Starting a Release

### 1. Kick off the release branch

`main` already has the correct `versionName` (bumped automatically when the previous
release branch was cut). Just go to **Actions → 1. Cut Release Branch → Run workflow**.

| Field | Example |
|---|---|
| Base branch | `main` (default) |
| Next version | *(leave blank)* auto-increments minor: `1.20.0` |
| Skip station check | *(leave off)* |

This workflow:
- Asks the live NSW API about every bundled train, metro, light rail and ferry stop, and stops here if
  a station's departure board would open empty or a stops data PR has been open for over a day. Run
  the same check any time with `python3 scripts/check_station_ids.py`
- Reads `versionName` from `main`'s `build.gradle.kts` (e.g. `1.19.0`)
- Creates and pushes `prod/1.19.0`
- Immediately bumps `versionName` on `main` to `1.20.0` (commit tagged `[skip ci]`)
- Pushing the branch automatically triggers `release-2-deploy-rc.yml`

### 2. Watch the automatic release pipeline

`release-2-deploy-rc.yml` runs on every push to `prod/**`:

```
code-quality
    └── build-android-release (signed AAB)
            └── tag-release-candidate  →  creates v1.19.0-RC1
                    └── distribute-google-play  →  uploads to GP Internal track

distribute-testflight  →  builds IPA + uploads to TestFlight  (runs in parallel)
```

The first push creates `v1.19.0-RC1`. Every subsequent push to the same branch
increments the counter: `v1.19.0-RC2`, `v1.19.0-RC3`, etc.

Each RC also creates or refreshes a **draft** GitHub Release for the upcoming
`v1.19.0`, with auto-generated notes covering everything merged into
`prod/1.19.0` so far. It stays a draft until you publish it (see below).

### 3. Test on Google Play Internal and TestFlight

- Install via Google Play internal track and TestFlight
- Validate both Android and iOS builds
- If a fix is needed: commit to `prod/1.19.0` and push → automatic RC bump + new GP + TF upload

---

## Step-by-Step: Shipping to Production

Once internal testing passes:

### 1. Promote to production (manual)

- **Android**: Google Play Console → your app → the latest internal build → Promote to Production
- **iOS**: App Store Connect → TestFlight → the latest build → Submit for App Store review

### 2. Publish the GitHub Release

Go to **GitHub → Releases**, open the draft for `v1.19.0` (kept current by every RC),
review the auto-generated notes, and click **Publish release**.

Publishing:
1. Creates the final `v1.19.0` tag at the current `prod/1.19.0` HEAD
2. Makes the release public
3. Fires `bump-after-release.yml` (the safety-net bump of `main`)

There is no separate tag step — publishing the draft does the tagging.

---

## Step-by-Step: iOS App Store Submission

TestFlight upload is automatic. App Store submission is manual from App Store Connect:

1. Go to **App Store Connect → TestFlight** and verify the latest build
2. Go to **App → App Store →+ Version** → select the TestFlight build
3. Submit for App Store review

---

## Branching Convention

| Branch | Purpose | CI/CD triggered |
|---|---|---|
| `main` | Active development | Build + Firebase distribution |
| `prod/{version}` | Release stabilisation | Android RC + Google Play Internal + iOS TestFlight |
| `{date}-{description}` | Feature/fix branches | Nothing (only on PR to main) |

**Never commit directly to `main` for a release.** Always go through a `prod/*` branch so
the RC tagging and Google Play upload pipeline runs.

---

## Versioning

### Android

| Property | Where | Who updates it |
|---|---|---|
| `versionName` | `androidApp/build.gradle.kts` | `release-1-cut.yml` (bumps `main` immediately after cutting the branch) |
| `versionCode` | GitHub repo variable `ANDROID_VERSION_CODE` | CI (increments on every release build) |

Each release build reads `ANDROID_VERSION_CODE`, increments it by 1, writes the new
value back to the variable, and passes it to Gradle. Debug builds read the value
without incrementing. The counter survives workflow renames because it lives in GitHub
Settings, not inside any workflow file.

### iOS

| Property | Where | Who updates it |
|---|---|---|
| `CFBundleShortVersionString` | `iosApp/iosApp/Info.plist` | `release-1-cut.yml` (bumps `main` immediately after cutting the branch) |
| `CFBundleVersion` | GitHub repo variable `IOS_BUILD_NUMBER` | CI (increments on every TestFlight upload) |

`CFBundleVersion` must be globally and strictly increasing across all App Store / TestFlight
uploads for this app — it does **not** reset when the marketing version changes.

### Git tags

| Pattern | Meaning | Created by |
|---|---|---|
| `v1.19.0-RC1` | First release candidate | `release-2-deploy-rc.yml` (automatic) |
| `v1.19.0-RC2` | Second RC after a fix | `release-2-deploy-rc.yml` (automatic) |
| `v1.19.0` | Final production release | Publishing the draft GitHub Release (GitHub UI) |

---

## Google Play Tracks

| Track | Use for | How to target |
|---|---|---|
| `internal` | Team dogfooding during RC cycle | Automatic via `release-2-deploy-rc.yml` |
| `production` | Full release | Google Play Console → promote from internal |

**There is no CI workflow for production upload.** Promoting from internal to production
is done manually in Google Play Console — this gives explicit human sign-off before
anything reaches users.

---

## Hotfixes During RC / After Shipping

**Fix flow: `main` first, then cherry-pick to `prod/*`.**

Never commit a fix directly only to the prod branch — it would be lost when the next
release cycle starts from `main`.

1. Fix the bug on `main` (commit normally, goes through PR/review as usual)
2. Cherry-pick the fix commit onto the prod branch:
   ```
   git cherry-pick <commit-sha>
   git push origin prod/1.19.0
   ```
3. Push to `prod/1.19.0` triggers `release-2-deploy-rc.yml` → new RC tag → GP Internal + TestFlight (and refreshes the draft release)
4. Validate on both platforms, then publish the draft GitHub Release when ready

**Patch release** (e.g. a critical fix after `v1.19.0` is already in production):

1. Fix on `main` first
2. Run **1. Cut Release Branch** — it reads the current `versionName` from `main`
   (already `1.20.0` if the previous release auto-bumped it)
3. If you need a `1.19.x` patch instead, manually create `prod/1.19.1` from the
   fix commit and set `versionName = "1.19.1"` in `build.gradle.kts` on that branch

---

## Checklist Before Publishing the Release

- [ ] Latest RC has been installed from Google Play Internal and validated
- [ ] Latest TestFlight build validated on iOS
- [ ] The station check passed in **1. Cut Release Branch**, or `python3 scripts/check_station_ids.py` was run by hand
- [ ] All required commits are on `prod/{version}` (no pending fixes)
- [ ] Draft release notes reviewed (regenerated on every RC, so finalise edits just before publishing)

---

## One-Time Setup: GitHub Repository Variables

Both `versionCode` (Android) and `CFBundleVersion` (iOS) are stored as **GitHub repository
variables** so they persist across workflow renames and file restructures.

### ANDROID_VERSION_CODE

1. Open Google Play Console → your app → a recent internal build → note the versionCode
2. Go to GitHub → Settings → Secrets and variables → Actions → **Variables** tab
3. Click **New repository variable**
   - Name: `ANDROID_VERSION_CODE`
   - Value: *(last deployed versionCode + 10, as a buffer)*
4. Done — all future release builds will auto-increment this and write it back

### IOS_BUILD_NUMBER

1. Open App Store Connect → your app → note the highest CFBundleVersion ever uploaded
2. Go to GitHub → Settings → Secrets and variables → Actions → **Variables** tab
3. Click **New repository variable**
   - Name: `IOS_BUILD_NUMBER`
   - Value: *(last uploaded build number + 10, as a buffer)*
4. Done — all future TestFlight uploads will auto-increment this and write it back

**How both work at build time:**
- Reads the variable, adds 1, writes the new value back via GitHub API, uses it for the build
- Gaps are fine — both Google Play and App Store only require each upload to be strictly greater than the last

---

## Required GitHub Secrets

All secrets are already configured. Reference only:

| Secret | Used by |
|---|---|
| `PAT_KRAIL_GITHUB` | RC tag creation, cut/bump commits, version code write-back |
| `ANDROID_KEYSTORE_FILE` | Android AAB signing |
| `ANDROID_KEYSTORE_PASSWORD` | Android AAB signing |
| `ANDROID_KEY_ALIAS` | Android AAB signing |
| `ANDROID_KEY_PASSWORD` | Android AAB signing |
| `GOOGLE_PLAY_SERVICE_ACCOUNT_JSON` | Google Play upload |
| `FIREBASE_GOOGLE_SERVICES_JSON_RELEASE` | Firebase (release) |
| `APPSTORE_PRIVATE_KEY` | iOS TestFlight |
| `APPSTORE_KEY_ID` | iOS TestFlight |
| `APPSTORE_ISSUER_ID` | iOS TestFlight |
| `IOS_DIST_SIGNING_KEY_BASE64` | iOS code signing certificate |
| `IOS_DIST_SIGNING_KEY_PASSWORD` | iOS code signing certificate |
| `IOS_PROVISIONING_PROFILE_NAME` | iOS provisioning profile |
| `FIREBASE_IOS_GOOGLE_INFO` | Firebase iOS |

## Required GitHub Variables

| Variable | Used by |
|---|---|
| `ANDROID_VERSION_CODE` | Android versionCode (auto-incremented) |
| `IOS_BUILD_NUMBER` | iOS CFBundleVersion (auto-incremented) |
| `DEVELOPMENT_TEAM` | iOS Xcode signing (Apple Team ID) |
| `APPLE_TEAM_ID` | iOS provisioning profile download |

---

## Troubleshooting

**RC tag already pushed but Google Play upload failed**
The RC tag is already created — just re-run only the `distribute-google-play` job
from the failed workflow run (GitHub Actions → re-run failed jobs).

**`release-1-cut.yml` fails with "branch already exists"**
The branch `prod/{version}` was already created. Either push directly to that branch
or choose a new version number.

**Can't publish the draft — `v{version}` tag already exists**
`v{version}` was already tagged (e.g. a previous publish). If it was a mistake, delete
the tag (`git push origin :refs/tags/v{version}`) and the matching release, then publish
the draft again.

**versionName in build not matching expected version**
`release-1-cut.yml` commits the bump to main. If you created the branch manually without
running `release-1-cut.yml`, update `versionName` in `androidApp/build.gradle.kts`
and `iosApp/iosApp/Info.plist` by hand and push.

**TestFlight upload rejected: bundle version must be higher**
The `IOS_BUILD_NUMBER` variable is behind the last uploaded build. Update the variable
in GitHub → Settings → Variables to a value higher than the last uploaded `CFBundleVersion`.

---

## CI/CD Status

### Android — ✅ Confirmed working (tested 2026-03-15)

End-to-end test on `prod/0.0.1-test` ([run #23094566868](https://github.com/ksharma-xyz/KRAIL/actions/runs/23094566868)):

| Job | Result |
|---|---|
| code-quality (Detekt) | ✅ passed |
| build-android-release (signed AAB) | ✅ passed |
| tag-release-candidate | ✅ created `v0.0.1-test-RC1` |
| distribute-google-play (Internal) | ✅ uploaded |

(`filippoLeporati93/android-release-signer` was removed — Gradle's signingConfig already signs the AAB.)
`r0adkll/upload-google-play@v1.1.5` runs on Node 24 (upgraded in v1.1.4). No further action needed.

### iOS TestFlight — ✅ Confirmed working (tested 2026-03-16)

End-to-end test on `03-14-autoamte_release_branch_ci___cd_strategy` ([run #23155733162](https://github.com/ksharma-xyz/KRAIL/actions/runs/23155733162)):

| Job | Result |
|---|---|
| Import Code-Signing Certificates | ✅ passed |
| Download Provisioning Profiles | ✅ passed |
| Resolve Swift Packages | ✅ passed |
| Build iOS App for Release | ✅ passed |
| Upload to TestFlight | ✅ passed |

Key fixes applied:
- Pinned Xcode to `~16` (latest-stable picked up pre-release Xcode 26.3)
- Separated SPM resolution step before Fastlane to avoid signing conflicts
- Used `update_code_signing_settings` to scope provisioning profile to `iosApp` target only (prevents SPM packages from rejecting it)
- Pre-build MapLibre via Gradle (IosArm64) before Xcode archive
