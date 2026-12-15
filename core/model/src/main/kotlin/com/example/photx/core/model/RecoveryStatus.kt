package com.example.photx.core.model

/**
 * Persisted lifecycle status of an account-scoped cross-device cloud recovery session.
 */
public enum class RecoveryStatus {
    IDLE,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED
}
