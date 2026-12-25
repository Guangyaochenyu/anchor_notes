package com.anchornotes.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * 分享出去的图片从哪儿拿。
 *
 * Android 7 以后不能把 file:// 地址交给别的 App（会抛 FileUriExposedException），
 * 所以分享图片得给人家一个 content:// 地址——这个 Provider 就是那个出口。
 *
 * 它只认 share 目录里的文件名，不认路径：
 * 免得外面塞个 ../ 把别的目录读出去。
 */
class ShareFileProvider : ContentProvider() {

    /** 分享图片放在哪儿。 */
    private fun shareDir(): File? {
        val ctx = context ?: return null
        return File(ctx.filesDir, "share")
    }

    override fun onCreate(): Boolean = true

    /** 别的 App 来读分享出来的图片。 */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val dir = shareDir() ?: return null
        val name = uri.lastPathSegment ?: return null
        if (name.contains("/") || name.contains("\\") || name == "." || name == "..") return null
        return try {
            if (!dir.exists()) dir.mkdirs()
            ParcelFileDescriptor.open(File(dir, name), ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (_: Throwable) {
            null
        }
    }

    override fun getType(uri: Uri): String? = "image/png"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0

    companion object {

        /**
         * 分享图片的 content:// 地址。
         *
         * 别的 App 拿这个地址去读我们导出的卡片：
         * 直接给 file:// 会被系统拦下来，所以得走 Provider。
         */
        fun uriFor(context: Context, name: String): Uri =
            Uri.parse("content://" + context.packageName + ".share/" + name)
    }
}
