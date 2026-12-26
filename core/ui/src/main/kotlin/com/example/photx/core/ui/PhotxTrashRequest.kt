package com.example.photx.core.ui

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi

/**
 * Asks the user to move [uris] to the system Trash, where they can be recovered for 30 days, rather
 * than deleting them outright.
 */
@RequiresApi(Build.VERSION_CODES.R)
public fun createTrashIntentSender(context: Context, uris: List<String>): IntentSender =
    MediaStore.createTrashRequest(context.contentResolver, uris.map(Uri::parse), true).intentSender
