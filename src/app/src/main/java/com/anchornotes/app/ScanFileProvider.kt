package com.anchornotes.app

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * 拍照的时候，相机要往 App 自己的目录里写照片。
 *
 * Android 7 以后不能把 file:// 地址交给别的 App（会抛 FileUriExposedException），
 * 所以得给相机一个 content:// 地址——这个 Provider 就是那个地址的出口。
 *
 * 它只干一件事：把「要写的那个照片文件」打开。
 * 别的（查、增、删、改）一律不管：扫描页的照片不是数据库里的东西，是文件。
 */
class ScanFileProvider : ContentProvider() {

    /** 扫描页的照片放在哪儿：这个 Provider 只认这个目录里的文件。 */
    private fun scanDir(): File? {
        val ctx = context ?: return null
        return File(ctx.filesDir, "scans")
    }

    override fun onCreate(): Boolean = true

    /** 相机来写照片：文件不存在就建一个，然后打开。 */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val dir = scanDir() ?: return null
        val name = uri.lastPathSegment ?: return null
        // 只认文件名，不认路径：免得外面塞个 ../ 把别的目录写了
        if (name.contains("/") || name.contains("\\") || name == "." || name == "..") return null
        return try {
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, name)
            ParcelFileDescriptor.open(
                file,
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE,
            )
        } catch (_: Throwable) {
            null
        }
    }

    override fun getType(uri: Uri): String? = "image/jpeg"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}