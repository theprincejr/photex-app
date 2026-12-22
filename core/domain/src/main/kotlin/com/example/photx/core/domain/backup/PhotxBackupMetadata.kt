package com.example.photx.core.domain.backup

import com.example.photx.core.common.AppError
import com.example.photx.core.common.Outcome

/**
 * Original media details that Telegram does not preserve for documents, carried by `#photx v2`
 * captions so another device can rebuild the timeline without downloading originals.
 *
 * Zero or `null` means the value was unavailable when the backup was made.
 */
public data class PhotxMediaDetails(
    public val fileName: String? = null,
    public val mimeType: String? = null,
    public val takenAtEpochMs: Long = 0L,
    public val width: Int = 0,
    public val height: Int = 0,
    public val durationMs: Long = 0L
)

/**
 * Immutable domain representation of the PhotX backup metadata embedded in a Telegram document
 * caption (`#photx v1`, or `#photx v2` when [details] are present).
 *
 * @property sha256 Lowercase 64-character hexadecimal SHA-256 digest of the exact uploaded bytes.
 * @property correlationToken Stable per-attempt correlation token persisted before sending.
 * @property details Original media details, or `null` for legacy `v1` backups.
 */
public data class PhotxBackupMetadata(
    public val sha256: String,
    public val correlationToken: String,
    public val details: PhotxMediaDetails? = null
) {
    init {
        require(SHA256_REGEX.matches(sha256)) {
            "SHA-256 must be a 64-character lowercase hexadecimal digest."
        }
        require(CORRELATION_TOKEN_REGEX.matches(correlationToken)) {
            "Correlation token must be 1..$MAX_CORRELATION_TOKEN_LENGTH safe non-whitespace characters."
        }
    }

    public companion object {
        public const val HEADER_PREFIX: String = "#photx"
        public const val HEADER_V1: String = "#photx v1"
        public const val HEADER_V2: String = "#photx v2"
        public const val MAX_CAPTION_LENGTH: Int = 200
        public const val MAX_V2_CAPTION_LENGTH: Int = 1024
        public const val MAX_FILE_NAME_LENGTH: Int = 255
        public const val MAX_MIME_TYPE_LENGTH: Int = 100
        public const val MAX_CORRELATION_TOKEN_LENGTH: Int = 64

        internal val SHA256_REGEX: Regex = Regex("^[0-9a-f]{64}$")
        internal val CORRELATION_TOKEN_REGEX: Regex = Regex("^[A-Za-z0-9._:-]{1,$MAX_CORRELATION_TOKEN_LENGTH}$")

        public fun isValidCorrelationToken(token: String): Boolean = CORRELATION_TOKEN_REGEX.matches(token)
    }
}

/**
 * Strict result of parsing a Telegram document caption into [PhotxBackupMetadata].
 */
public sealed interface BackupMetadataDecodeResult {
    public data class Valid(public val metadata: PhotxBackupMetadata) : BackupMetadataDecodeResult

    /** Ordinary Telegram document caption (or empty caption) without a `#photx` header. */
    public data object NotPhotxMetadata : BackupMetadataDecodeResult

    /** Recognized `#photx` header carrying an unsupported schema version. */
    public data class UnsupportedVersion(public val versionRaw: String) : BackupMetadataDecodeResult

    /** `#photx` metadata header present, but fields are missing, invalid, unknown, or oversized. */
    public data class Malformed(public val reason: String) : BackupMetadataDecodeResult
}

/**
 * Deterministic encoder/decoder for `#photx` Telegram document captions.
 *
 * `v1` (`<= 200` chars) is strict. `v2` keeps `sha256` and `corr` strict, but ignores unknown or
 * unusable detail fields so a cosmetic problem can never make a backup unrecoverable.
 */
public object PhotxBackupMetadataCodec {
    private const val KEY_SHA256 = "sha256"
    private const val KEY_CORR = "corr"
    private const val KEY_NAME = "name"
    private const val KEY_MIME = "mime"
    private const val KEY_TAKEN_AT = "taken_at"
    private const val KEY_WIDTH = "w"
    private const val KEY_HEIGHT = "h"
    private const val KEY_DURATION = "dur"
    private val DETAIL_KEYS = setOf(KEY_NAME, KEY_MIME, KEY_TAKEN_AT, KEY_WIDTH, KEY_HEIGHT, KEY_DURATION)

    public fun encode(metadata: PhotxBackupMetadata): Outcome<String, AppError.Validation> {
        val details = metadata.details
        val maxLength = maxCaptionLength(isV2 = details != null)
        val caption = buildString {
            append(if (details == null) PhotxBackupMetadata.HEADER_V1 else PhotxBackupMetadata.HEADER_V2)
            append('\n')
            append(KEY_SHA256)
            append(':')
            append(metadata.sha256)
            append('\n')
            append(KEY_CORR)
            append(':')
            append(metadata.correlationToken)
            details?.let { appendDetails(it) }
        }
        return if (caption.length > maxLength) {
            Outcome.Failure(
                AppError.Validation(
                    "Encoded PhotX caption length (${caption.length}) exceeds $maxLength characters."
                )
            )
        } else {
            Outcome.Success(caption)
        }
    }

    private fun maxCaptionLength(isV2: Boolean): Int =
        if (isV2) PhotxBackupMetadata.MAX_V2_CAPTION_LENGTH else PhotxBackupMetadata.MAX_CAPTION_LENGTH

    private fun StringBuilder.appendDetails(details: PhotxMediaDetails) {
        details.fileName?.let(::toSafeFileName)?.let { append("\n$KEY_NAME:$it") }
        details.mimeType?.let(::toSingleLine)
            ?.takeIf { it.isNotEmpty() && it.length <= PhotxBackupMetadata.MAX_MIME_TYPE_LENGTH }
            ?.let { append("\n$KEY_MIME:$it") }
        if (details.takenAtEpochMs > 0L) append("\n$KEY_TAKEN_AT:${details.takenAtEpochMs}")
        if (details.width > 0) append("\n$KEY_WIDTH:${details.width}")
        if (details.height > 0) append("\n$KEY_HEIGHT:${details.height}")
        if (details.durationMs > 0L) append("\n$KEY_DURATION:${details.durationMs}")
    }

    public fun decode(caption: String?): BackupMetadataDecodeResult {
        val lines = caption
            ?.replace("\r\n", "\n")
            ?.trim()
            ?.split('\n')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        val header = lines.firstOrNull()
        val isV2 = header == PhotxBackupMetadata.HEADER_V2
        val maxLength = maxCaptionLength(isV2)
        return when {
            header == null || !isPhotxHeader(header) -> BackupMetadataDecodeResult.NotPhotxMetadata

            caption != null && caption.length > maxLength ->
                BackupMetadataDecodeResult.Malformed("Caption length (${caption.length}) exceeds $maxLength chars.")

            !isV2 && header != PhotxBackupMetadata.HEADER_V1 ->
                BackupMetadataDecodeResult.UnsupportedVersion(
                    versionRaw = header.removePrefix(PhotxBackupMetadata.HEADER_PREFIX).trim()
                )

            else -> parseFields(lines.drop(1), isV2)
        }
    }

    private fun isPhotxHeader(firstLine: String): Boolean = firstLine == PhotxBackupMetadata.HEADER_PREFIX ||
        firstLine.startsWith("${PhotxBackupMetadata.HEADER_PREFIX} ")

    private fun parseFields(fieldLines: List<String>, isV2: Boolean): BackupMetadataDecodeResult {
        val values = LinkedHashMap<String, String>()
        var error: BackupMetadataDecodeResult.Malformed? = null
        for (line in fieldLines) {
            val parsed = if (isV2) parseV2FieldLine(line, values) else parseFieldLine(line, values)
            if (parsed != null) {
                error = parsed
                break
            }
        }
        val sha256 = values[KEY_SHA256]
        val corr = values[KEY_CORR]
        return when {
            error != null -> error

            sha256 == null -> BackupMetadataDecodeResult.Malformed("Missing required sha256 field.")

            corr == null -> BackupMetadataDecodeResult.Malformed("Missing required corr field.")

            else -> BackupMetadataDecodeResult.Valid(
                PhotxBackupMetadata(
                    sha256 = sha256,
                    correlationToken = corr,
                    details = if (isV2) values.toDetails() else null
                )
            )
        }
    }

    private fun parseV2FieldLine(
        line: String,
        values: MutableMap<String, String>
    ): BackupMetadataDecodeResult.Malformed? {
        val key = line.substringBefore(':').trim()
        if (key == KEY_SHA256 || key == KEY_CORR) return parseFieldLine(line, values)
        if (key in DETAIL_KEYS && ':' in line) values.putIfAbsent(key, line.substringAfter(':').trim())
        return null
    }

    private fun Map<String, String>.toDetails(): PhotxMediaDetails = PhotxMediaDetails(
        fileName = this[KEY_NAME]?.let(::toSafeFileName),
        mimeType = this[KEY_MIME]?.takeIf { it.isNotEmpty() && it.length <= PhotxBackupMetadata.MAX_MIME_TYPE_LENGTH },
        takenAtEpochMs = this[KEY_TAKEN_AT]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
        width = this[KEY_WIDTH]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        height = this[KEY_HEIGHT]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        durationMs = this[KEY_DURATION]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    )

    private fun parseFieldLine(
        line: String,
        values: MutableMap<String, String>
    ): BackupMetadataDecodeResult.Malformed? {
        val separatorIndex = line.indexOf(':')
        if (separatorIndex <= 0) {
            return BackupMetadataDecodeResult.Malformed("Expected key:value line, got '$line'.")
        }
        val key = line.substring(0, separatorIndex).trim()
        val value = line.substring(separatorIndex + 1).trim()
        return when (key) {
            KEY_SHA256 -> validateField(key, value, PhotxBackupMetadata.SHA256_REGEX, values)
            KEY_CORR -> validateField(key, value, PhotxBackupMetadata.CORRELATION_TOKEN_REGEX, values)
            else -> BackupMetadataDecodeResult.Malformed("Unknown metadata field '$key'.")
        }
    }

    private fun validateField(
        key: String,
        value: String,
        regex: Regex,
        values: MutableMap<String, String>
    ): BackupMetadataDecodeResult.Malformed? = when {
        key in values -> BackupMetadataDecodeResult.Malformed("Duplicate $key field.")

        !regex.matches(value) -> BackupMetadataDecodeResult.Malformed("Invalid $key format.")

        else -> {
            values[key] = value
            null
        }
    }
}

private const val MAX_EXTENSION_LENGTH = 10

private fun toSingleLine(value: String): String =
    value.map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }.joinToString("").trim()

/** Keeps the extension when shortening, because restored files depend on it. */
private fun toSafeFileName(value: String): String? {
    val clean = toSingleLine(value)
    val max = PhotxBackupMetadata.MAX_FILE_NAME_LENGTH
    if (clean.length <= max) return clean.ifEmpty { null }
    val extension = clean.substringAfterLast('.', "").takeIf { it.length in 1..MAX_EXTENSION_LENGTH }
    val suffix = extension?.let { ".$it" }.orEmpty()
    return clean.take(max - suffix.length).dropLastWhile { it.isHighSurrogate() } + suffix
}
