package com.rdxcam.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.OutputStream

data class Photo(val uri: Uri, val name: String) {
    val isEnhanced get() = name.endsWith(PhotoStore.ENHANCED)
    val shotId get() = name.removeSuffix(PhotoStore.ENHANCED).removeSuffix(PhotoStore.ORIGINAL)
}

/** MediaStore access. minSdk 29 means no storage permission is needed for our own files. */
class PhotoStore(private val context: Context) {
    private val resolver = context.contentResolver
    private val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun saveFile(source: File, name: String): Uri =
        insert(name) { out -> source.inputStream().use { it.copyTo(out) } }

    fun insert(name: String, write: (OutputStream) -> Unit): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(collection, values)) { "Could not create photo" }
        try {
            checkNotNull(resolver.openOutputStream(uri)).use(write)
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null)
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
        return uri
    }

    /** Copies capture metadata. Pixels are already rotated, so orientation is reset. */
    fun copyExif(source: File, target: Uri) {
        val from = ExifInterface(source)
        resolver.openFileDescriptor(target, "rw")?.use { fd ->
            val to = ExifInterface(fd.fileDescriptor)
            TAGS.forEach { tag -> from.getAttribute(tag)?.let { to.setAttribute(tag, it) } }
            to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            to.saveAttributes()
        }
    }

    fun list(): List<Photo> {
        val result = mutableListOf<Photo>()
        resolver.query(
            collection,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME),
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
            arrayOf("$FOLDER%"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                result += Photo(ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1))
            }
        }
        return result
    }

    fun delete(uri: Uri): Boolean =
        runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)

    companion object {
        val FOLDER = "${Environment.DIRECTORY_PICTURES}/RDX CAM/"
        const val ORIGINAL = "_ORIG.jpg"
        const val ENHANCED = "_ENH.jpg"
        private val TAGS = listOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH
        )
    }
}
