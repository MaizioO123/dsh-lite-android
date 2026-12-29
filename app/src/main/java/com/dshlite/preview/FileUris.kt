package com.dshlite.preview

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/** Best-effort deletion for SAF document URIs (and plain content URIs). */
object FileUris {
    fun delete(context: Context, uri: Uri) {
        val resolver = context.contentResolver
        val deleted = runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                DocumentsContract.deleteDocument(resolver, uri)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (!deleted) {
            runCatching { resolver.delete(uri, null, null) }
        }
    }
}
