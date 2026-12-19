package com.asterfall.accountbook.data.backup

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import com.asterfall.accountbook.domain.repository.BackupInfo
import com.asterfall.accountbook.domain.repository.BackupNames
import java.io.File
import java.io.IOException
import java.io.InputStream

internal data class DocumentRef(val uri: String, val name: String, val hash: String)

internal interface BackupDocuments {
    fun open(uri: String): InputStream
    fun write(uri: String, file: File)
    fun name(uri: String): String
    fun location(document: DocumentRef): String = document.name
    fun authorize(tree: String): String
    fun available(tree: String): Boolean = true
    fun create(tree: String, info: BackupInfo): String
    fun remove(tree: String, document: DocumentRef)
}

internal class AndroidDocuments(private val resolver: ContentResolver) : BackupDocuments {
    override fun open(uri: String) = resolver.openInputStream(Uri.parse(uri)) ?: throw IOException()

    override fun write(uri: String, file: File) {
        val output = resolver.openOutputStream(Uri.parse(uri), "wt") ?: throw IOException()
        output.use { target -> file.inputStream().use { it.copyTo(target) } }
    }

    override fun name(uri: String): String {
        val column = OpenableColumns.DISPLAY_NAME
        val rows = resolver.query(Uri.parse(uri), arrayOf(column), null, null, null)
        return rows?.use { if (it.moveToFirst()) it.getString(0) else null } ?: throw IOException()
    }

    override fun location(document: DocumentRef): String {
        val uri = Uri.parse(document.uri)
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        return if (id?.endsWith(document.name) ==
            true
        ) {
            id
        } else {
            "${uri.authority} / ${document.name}"
        }
    }

    override fun authorize(tree: String): String {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val uri = Uri.parse(tree)
        resolver.takePersistableUriPermission(uri, flags)
        if (!available(tree)) throw SecurityException()
        return name(root(uri).toString())
    }

    override fun available(tree: String): Boolean {
        val uri = Uri.parse(tree)
        val granted = resolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!granted) return false
        val columns = arrayOf(Document.COLUMN_FLAGS, Document.COLUMN_MIME_TYPE)
        return resolver.query(root(uri), columns, null, null, null)?.use {
            it.moveToFirst() && it.getString(1) == Document.MIME_TYPE_DIR &&
                it.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE != 0
        } == true
    }

    private fun root(tree: Uri) = DocumentsContract.buildDocumentUriUsingTree(
        tree,
        DocumentsContract.getTreeDocumentId(tree)
    )

    private fun children(tree: Uri): Map<String, String> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree,
            DocumentsContract.getTreeDocumentId(tree)
        )
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
        val rows = resolver.query(uri, columns, null, null, null) ?: throw IOException()
        return rows.use {
            buildMap { while (rows.moveToNext()) put(rows.getString(0), rows.getString(1)) }
        }
    }

    override fun create(tree: String, info: BackupInfo): String {
        val uri = Uri.parse(tree)
        val existing = children(uri)
        val filename = BackupNames.automatic(info, existing.values.toSet())
        val created = DocumentsContract.createDocument(
            resolver,
            root(uri),
            "application/octet-stream",
            filename
        ) ?: throw IOException()
        if (DocumentsContract.getDocumentId(created) in existing) throw IOException()
        return created.toString()
    }

    override fun remove(tree: String, document: DocumentRef) {
        val uri = Uri.parse(document.uri)
        val directory = Uri.parse(tree)
        val id = DocumentsContract.getDocumentId(uri)
        val expected = DocumentsContract.buildDocumentUriUsingTree(directory, id)
        if (expected == uri && children(directory)[id] == document.name) {
            DocumentsContract.deleteDocument(resolver, uri)
        }
    }
}
