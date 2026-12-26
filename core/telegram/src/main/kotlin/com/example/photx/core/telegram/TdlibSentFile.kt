package com.example.photx.core.telegram

import org.drinkless.tdlib.TdApi

/**
 * The file carried by a message, whichever type Telegram filed it under. Backups are sent as plain
 * documents, but Telegram can still classify some, such as GIFs, as animations, videos or audio.
 */
internal class TdlibSentFile private constructor(
    val file: TdApi.File?,
    val fileName: String?,
    val mimeType: String?,
    val thumbnail: TdApi.Thumbnail?,
    val minithumbnail: TdApi.Minithumbnail?,
    val caption: TdApi.FormattedText?
) {
    companion object {
        fun from(content: TdApi.MessageContent?): TdlibSentFile? = when (content) {
            is TdApi.MessageDocument -> content.document?.let {
                TdlibSentFile(it.document, it.fileName, it.mimeType, it.thumbnail, it.minithumbnail, content.caption)
            }

            is TdApi.MessageAnimation -> content.animation?.let {
                TdlibSentFile(it.animation, it.fileName, it.mimeType, it.thumbnail, it.minithumbnail, content.caption)
            }

            is TdApi.MessageVideo -> content.video?.let {
                TdlibSentFile(it.video, it.fileName, it.mimeType, it.thumbnail, it.minithumbnail, content.caption)
            }

            is TdApi.MessageAudio -> content.audio?.let {
                TdlibSentFile(it.audio, it.fileName, it.mimeType, null, null, content.caption)
            }

            else -> null
        }
    }
}
