# PhotX Data Integrity Invariants

1. **Zero Unverified Deletions:** No local original may be deleted or marked `CLOUD_ONLY` without live remote Saved Messages verification (`verifyRemoteBackupForDeletion`) and confirmed `MediaStore` deletion.
2. **No Blind Uncertain Retries:** An upload with `upload_attempt_uncertain = 1` must never be re-uploaded on `NotFound`, `Ambiguous`, `SearchIncomplete`, or terminal `Failed` outcomes.
3. **Byte-Level Identity Verification:** Promoting a local item to `SYNCED` during cloud discovery/recovery requires fresh streaming SHA-256 equality against the remote `#photx v1` digest, verified against a stable local-source fingerprint (`localUri`, `sizeBytes`, `dateModifiedEpochMs`, `generationModified`).
4. **Canonical Deduplication:** Identical SHA-256 content never creates duplicate backup records; duplicate cloud messages are tracked idempotently without overwriting primary references.
5. **Idempotent Restoration:** Concurrent or crash-interrupted `restoreCloudItemToDevice` calls never produce duplicate `MediaStore` copies; `PendingRestoreEntity` + SHA-256 verification ensure single-copy adoption or cleanup.
6. **Atomic Recovery Progress & Fencing:** `CloudRecoveryEngine` commits recovered records, `ProcessedRecoveryMessageEntity`, counters, and `nextCursorMessageId` in one Room `@Transaction` guarded by `leaseOwner`, `fencingToken`, and `leaseExpiresAtEpochMs`.
