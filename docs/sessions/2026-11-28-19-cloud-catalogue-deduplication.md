# Session 19 — Cloud Catalogue Deduplication & Local Media Matching (`fix/cloud-catalogue-deduplication`)

## Root Cause
1. `DefaultGalleryRepository.discoverCloudOnlyMedia` ran without `reconcileMutex`, racing with `refreshLocalMedia`.
2. `MediaDao.upsertDiscoveredCloudOnly` checked only `(telegram_chat_id, telegram_message_id)` and `sha256`, skipping `upload_correlation_token`.
3. Local `LOCAL_ONLY` items in Room have `sha256 = NULL` until staged for upload, so `findBySha256` missed existing local photos and inserted duplicate `CLOUD_ONLY` rows.
4. `observeTimelinePagingSource`, `observeTotalCount`, `observeBackupStatusCounts`, `LocalReconciliationDao.observeRecentItems`, and `FolderBackupDao.observeFolderSummaries` did not filter `dedup_canonical_id IS NULL`.

## Solution
- **Identity Hierarchy (`MediaDao.upsertDiscoveredCloudOnly`):** Transactionally checks `upload_correlation_token` -> `(telegram_chat_id, telegram_message_id)` -> `sha256` (ordered with `local_uri IS NOT NULL` first).
- **Local Promotion:** Matching `LOCAL_ONLY` / `QUEUED` / `FAILED` local items are promoted to `SYNCED` (`promoteLocalMatchToSynced`), preserving `local_uri`, `local_thumb_path`, `folder_id`, and `taken_at`.
- **Duplicate Skipping:** Duplicate Telegram messages with the same `sha256` or correlation token as an already-backed-up item return `DUPLICATE_CLOUD_SKIPPED` without overwriting the primary Telegram ref.
- **SHA-256 Backfill:** `discoverCloudOnlyMedia` computes missing local `sha256` hashes via streaming `UploadFileStager.computeSha256` inside `reconcileMutex`.

## Verification
- **Unit Tests:** `141/141` passed across `37` suites (including `CloudCatalogueDeduplicationTest`), `spotlessCheck`, `detekt`, `lintDebug`, `:app:assembleDebug`.
- **Live Emulator (`PhotX_API_36_x86_64`):** Before sync `19` (`CLOUD_ONLY=6, LOCAL_ONLY=4, SYNCED=9`); after Sync 1 `22` (`CLOUD_ONLY=9, LOCAL_ONLY=4, SYNCED=9`); after Sync 2, Sync 3, and Force-Stop + Sync 4 `22` (`CLOUD_ONLY=9, LOCAL_ONLY=4, SYNCED=9`), with UI reporting `19 PhotX backup(s) · 18 matched · 1 duplicate skipped · 0 new cloud-only · 449 ignored.`
