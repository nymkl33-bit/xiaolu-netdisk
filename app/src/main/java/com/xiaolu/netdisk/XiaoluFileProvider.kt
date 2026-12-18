package com.xiaolu.netdisk

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/** 极简 FileProvider：把本地文件以 content:// 形式分享给播放器/安装器。 */
class XiaoluFileProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val path = uri.path ?: throw FileNotFoundException(uri.toString())
        val file = File(path)
        if (!file.exists()) throw FileNotFoundException(path)
        val m = if (mode.contains("w")) ParcelFileDescriptor.MODE_READ_WRITE
        else ParcelFileDescriptor.MODE_READ_ONLY
        return ParcelFileDescriptor.open(file, m)
    }

    override fun getType(uri: Uri): String? {
        val name = uri.path?.lowercase() ?: return null
        return when {
            name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".mov") -> "video/*"
            name.endsWith(".mp3") || name.endsWith(".m4a") || name.endsWith(".ogg") -> "audio/*"
            name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") -> "image/*"
            name.endsWith(".apk") -> "application/vnd.android.package-archive"
            else -> "*/*"
        }
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? = null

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
