package com.xiaolu.netdisk

import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/** 极简 FileProvider：把本地文件以 content:// 形式分享给播放器/安装器。
 * 只读、白名单目录（files/cache/外部专属目录），路径穿越一律拒绝。 */
class XiaoluFileProvider : android.content.ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun resolve(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException(uri.toString())
        val path = uri.path ?: throw FileNotFoundException(uri.toString())
        val file = File(path).canonicalFile
        val roots = listOfNotNull(
            ctx.filesDir, ctx.cacheDir, ctx.getExternalFilesDir(null)
        ).map { it.canonicalFile }
        if (roots.none { root ->
                file.path == root.path || file.path.startsWith(root.path + File.separator)
            }) throw FileNotFoundException("path not allowed")
        if (!file.isFile) throw FileNotFoundException(path)
        return file
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode.contains("w") || mode.contains("+"))
            throw FileNotFoundException("read only")
        return ParcelFileDescriptor.open(
            resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? {
        val ext = uri.path?.substringAfterLast('.', "")?.lowercase() ?: return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: when (ext) {
                "mkv" -> "video/x-matroska"
                "apk" -> "application/vnd.android.package-archive"
                else -> "application/octet-stream"
            }
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val file = try { resolve(uri) } catch (_: Throwable) { return null }
        val cols = projection?.toList()
            ?: listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols.toTypedArray())
        cursor.addRow(cols.map { col ->
            when (col) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        })
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        fun uriFor(file: File): Uri = Uri.Builder()
            .scheme("content")
            .authority("com.xiaolu.netdisk.fileprovider")
            .path(file.absolutePath)
            .build()
    }
}
