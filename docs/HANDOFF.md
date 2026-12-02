# PhotX — Session Handoff Workflow

> **For the next AI session:** Read this file first, run `git status --short` and `git stash list` to confirm workspace state, and continue from **Immediate Next Steps** below.

---

## 1. Current Repository & Release State

- **Active Branch:** `fix/cloud-catalogue-deduplication` (branched from `main` at `f08d85c`).
- **Latest `main` Commit:** `f08d85c` — `Merge feat/folder-wise-backup for PhotX 0.1.0-beta.2`.
- **Published GitHub Releases (do NOT overwrite):**
  - `v0.1.0-beta.1` (`c4d8695`)
  - `v0.1.0-beta.2` (`f08d85c`, `versionCode = 2`)
- **Preserved Stashes (do NOT drop):**
  - `stash@{0}`: `On feat/phase2c-ui-foundation: wip: phase2c-ui-foundation-designsystem`
  - `stash@{1}`: `On feat/phase2-media-and-data: pre-main-sync-uncommitted-hardening`
- **Release Signing Keystore (outside Git, do NOT delete or commit):**
  - `%USERPROFILE%\.photx\signing\photx-beta.jks`
  - `%USERPROFILE%\.photx\signing\signing.properties`
  - Cert SHA-256: `f937d12bb60b20177abb2d63b2ed3d392dd713f8bfc7a81d7628b171e1ecff4f`

---

## 2. Uncommitted Work on `fix/cloud-catalogue-deduplication`

All changes below are implemented and verified, awaiting user review/commit:

1. **Idempotent Cloud Catalogue Deduplication & Local Media Matching:**
   - [MediaDao.kt](file:///c:/Users/harik/Videos/Projects/PhotX/core/database/src/main/kotlin/com/example/photx/core/database/MediaDao.kt): Transactional `upsertDiscoveredCloudOnly` matching `upload_correlation_token` -> `(telegram_chat_id, telegram_message_id)` -> canonical `sha256` (preferring local rows). Promotes matching `LOCAL_ONLY`/`QUEUED`/`FAILED` rows to `SYNCED` (`promoteLocalMatchToSynced`) while preserving `local_uri`, `local_thumb_path`, `folder_id`, and `taken_at`; skips duplicate Telegram docs (`DUPLICATE_CLOUD_SKIPPED`) without overwriting primary refs; filters `dedup_canonical_id IS NULL` in timeline/count queries.
   - [LocalReconciliationDao.kt](file:///c:/Users/harik/Videos/Projects/PhotX/core/database/src/main/kotlin/com/example/photx/core/database/LocalReconciliationDao.kt) & [FolderBackupDao.kt](file:///c:/Users/harik/Videos/Projects/PhotX/core/database/src/main/kotlin/com/example/photx/core/database/FolderBackupDao.kt): Added `dedup_canonical_id IS NULL` filtering.
   - [DefaultGalleryRepository.kt](file:///c:/Users/harik/Videos/Projects/PhotX/core/data/src/main/kotlin/com/example/photx/core/data/DefaultGalleryRepository.kt) & [DataModule.kt](file:///c:/Users/harik/Videos/Projects/PhotX/core/data/src/main/kotlin/com/example/photx/core/data/di/DataModule.kt): Serialized `discoverCloudOnlyMedia()` with `reconcileMutex` and backfilled missing local `sha256` digests via `UploadFileStager.computeSha256`.
   - [GalleryRepository.kt](file:///c:/Users/harik/Videos/Projects/PhotX/core/domain/src/main/kotlin/com/example/photx/core/domain/gallery/GalleryRepository.kt), [GalleryViewModel.kt](file:///c:/Users/harik/Videos/Projects/PhotX/feature/gallery/src/main/kotlin/com/example/photx/feature/gallery/GalleryViewModel.kt), [BackupAndSearchScreens.kt](file:///c:/Users/harik/Videos/Projects/PhotX/feature/gallery/src/main/kotlin/com/example/photx/feature/gallery/BackupAndSearchScreens.kt): Detailed `CloudDiscoverySummary` counts and `BackupFeedbackBanner`.
   - [CloudCatalogueDeduplicationTest.kt](file:///c:/Users/harik/Videos/Projects/PhotX/core/data/src/test/kotlin/com/example/photx/core/data/CloudCatalogueDeduplicationTest.kt): Full regression suite.
2. **Gallery Sync Badge Clarification:**
   - [PhotxSyncStatusBadge.kt](file:///c:/Users/harik/Videos/Projects/PhotX/core/ui/src/main/kotlin/com/example/photx/core/ui/PhotxSyncStatusBadge.kt): `PhotxBadgeDisplayMode.SMART` now renders the backed-up badge for `SYNCED` items while hiding `LOCAL_ONLY` and keeping `CLOUD_ONLY`.
   - [PhotxUiComponentsTest.kt](file:///c:/Users/harik/Videos/Projects/PhotX/core/ui/src/test/kotlin/com/example/photx/core/ui/PhotxUiComponentsTest.kt): Unit test for `SMART` badge visibility.
3. **Documentation Updated:**
   - `docs/PROGRESS.md`, `docs/GLOSSARY.md`, `docs/INTERVIEW_PREP.md`, `docs/sessions/2026-11-28-19-cloud-catalogue-deduplication.md`.

---

## 3. Environment & Verification Commands (Windows PowerShell)

```powershell
$env:JAVA_HOME = "C:\Users\harik\AppData\Local\Programs\Android Studio\jbr"
.\gradlew.bat spotlessCheck detekt testDebugUnitTest :core:common:test :core:model:test :core:domain:test lintDebug :app:assembleDebug --no-daemon --max-workers=2
```

- **Emulator:** `PhotX_API_36_x86_64` (TDLib `@PrinceJr` session).
- **Latest Verification Status:**
  - Full suite passed (`141/141` across `37` suites) after deduplication changes, and `:core:ui:spotlessCheck :core:ui:detekt :core:ui:testDebugUnitTest :feature:gallery:testDebugUnitTest :app:assembleDebug` + live emulator visual check passed after the `PhotxSyncStatusBadge` update.

---

## 4. Immediate Next Steps for Next Session

1. **Review & Commit:** When the user approves, run the full verification suite above, commit `fix/cloud-catalogue-deduplication`, merge into `main`, and push.
2. **Optional Release / Physical Device Validation:** If requested, test on a physical Android device via ADB and/or cut `v0.1.0-beta.3` signed with `%USERPROFILE%\.photx\signing\photx-beta.jks`.
3. **Next Feature Milestone:** **Phase 5 — Cloud Video Streaming & Restoration** (or any user-prioritized work).

---

## 5. Quick Start Prompt for a New Session

Copy and paste this into a fresh conversation:

> Read `docs/HANDOFF.md` and check `git status --short` on branch `fix/cloud-catalogue-deduplication`. Pick up from there.
