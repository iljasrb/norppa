package app.norppa.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract

/**
 * A tree URI's own name. `content://com.android.externalstorage.documents/tree/primary%3ADownload`
 * says nothing to a person, and the confirmation after a download names the folder it landed in.
 */
fun folderDisplayName(resolver: ContentResolver, tree: Uri): String? = runCatching {
    val document = DocumentsContract.buildDocumentUriUsingTree(
        tree,
        DocumentsContract.getTreeDocumentId(tree),
    )
    resolver.query(
        document,
        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
}.getOrNull()
