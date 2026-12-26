# PhotX Backup State Machine

## SyncState Enum (`core/model/.../SyncState.kt`)
- `LOCAL_ONLY` -> `{QUEUED}` (plus explicit evidence-backed remote reconciliation transition to `SYNCED` via `SyncStateDao` when remote backup + local SHA-256 match are verified).
- `QUEUED` -> `{UPLOADING, FAILED}` (plus evidence-backed reconciliation to `SYNCED` when already backed up).
- `UPLOADING` -> `{SYNCED, FAILED}`
- `SYNCED` -> `{CLOUD_ONLY}` (plus `MediaDao.detachEditedLocalCopy`: when a fresh local SHA-256 differs from the backup, the edited file returns to `LOCAL_ONLY` and the original backup is kept as a separate `CLOUD_ONLY` item).
- `CLOUD_ONLY` -> `{SYNCED, FAILED}`
- `FAILED` -> `{QUEUED}` (plus evidence-backed reconciliation to `SYNCED` when verified remotely).

## Enforcement Rules
1. All transitions must pass through `SyncStateTransitionValidator` inside an atomic Room `@Transaction` CAS method in `SyncStateDao` / `MediaDao`.
2. Direct SQL updates to `sync_state` without source-state CAS validation and affected-row checks are forbidden.
3. Uncertain uploads (`UPLOADING` with `upload_attempt_uncertain = 1`) must never transition to `FAILED`/`QUEUED` until reconciled against Telegram Saved Messages. Only a complete `NotFound` queues one again; `StillSending`, `Ambiguous`, `SearchIncomplete` and `Failed` leave it uncertain.
4. An uncertain upload never blocks the rest of the queue. The worker holding the lease reconciles what it can, then uploads the other items.
5. Problems that affect every item (Telegram offline, signed out) leave items `QUEUED`. Only a problem with one item marks it `FAILED`.
