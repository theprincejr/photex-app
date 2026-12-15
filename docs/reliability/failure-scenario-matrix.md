# PhotX Failure Scenario Matrix

| Scenario | Subsystem | Required Handling | Verification Target |
|---|---|---|---|
| Upload succeeds remotely, process dies before Room commit | `SequentialBackupEngine` | `upload_attempt_uncertain = 1` + persisted `UploadReconciliationEntity` cursor; reconcile via correlation token before any retry | `SequentialBackupEngineTest` |
| Telegram reconciliation hits `maxPages` before finding match | `TdlibBackupGateway`, `UploadReconciliationDao` | Return `SearchIncomplete(nextCursor)` and persist `nextCursorMessageId` scoped to `(mediaId, correlationToken, accountUserId, chatId)` | `TdlibBackupGatewayTest`, `SequentialBackupEngineTest` |
| Stale worker holds expired backup/recovery lease | `BackupLeaseDao`, `RecoverySessionDao` | Fencing token check inside atomic Room `@Transaction` rejects stale writes with 0 rows modified | `Migration1To2AndLeaseTest`, `CloudRecoveryEngineTest` |
| Local file edited after backup (same name/size/mtime) | `CloudRecoveryEngine` | Fresh streaming SHA-256 + `GENERATION_MODIFIED`/size/mtime check rejects promotion; remote backup stays `CLOUD_ONLY` + persisted `RecoveryIntegrityConflictEntity` | `CloudRecoveryEngineTest` |
| Crash between `MediaStore` insert and Room `CLOUD_ONLY -> SYNCED` commit | `DefaultGalleryRepository`, `PendingRestoreDao` | Persist `PendingRestoreEntity` with deterministic `recoveryMarkerName` before insert; compensate by deleting or adopting verified candidate on restart | `CloudViewerAndRestoreTest` |
| User cancels Free Up Space or remote verification fails | `DefaultGalleryRepository` | `CLOUD_ONLY` transition never occurs; item stays `SYNCED` | `CloudOnlyAndThumbnailTest` |
