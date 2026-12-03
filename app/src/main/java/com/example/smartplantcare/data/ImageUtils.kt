package com.example.smartplantcare.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

object ImageUtils {

    private const val IMAGE_DIR = "plant_images"
    private const val FILENAME_PREFIX = "plant_"
    private const val FILENAME_SUFFIX = ".jpg"
    private const val JPEG_QUALITY = 90

    fun saveBitmapToInternalStorage(context: Context, bitmap: Bitmap): String {
        val dir = File(context.filesDir, IMAGE_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val filename = FILENAME_PREFIX + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().take(8) + FILENAME_SUFFIX
        val file = File(dir, filename)
        val compressed = FileOutputStream(file).use { outputStream ->
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, outputStream)
            outputStream.flush()
            ok
        }
        if (!compressed) {
            runCatching { file.delete() }
            throw IOException("Failed to compress bitmap to $filename")
        }
        return file.absolutePath
    }

    fun loadBitmapFromPath(filePath: String): Bitmap? {
        return try {
            val decoded = BitmapFactory.decodeFile(filePath) ?: return null
            val rotation = com.example.smartplantcare.ML.ImageProcessor.readExifRotationDegrees(filePath)
            com.example.smartplantcare.ML.ImageProcessor.orientBitmap(decoded, rotation)
        } catch (e: Exception) {
            null
        }
    }

    fun deleteImage(filePath: String): Boolean {
        return try {
            File(filePath).delete()
        } catch (e: Exception) {
            false
        }
    }

    fun loadResizedBitmap(context: Context, imagePathOrUri: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (imagePathOrUri.isBlank()) return null
        return try {
            val resolver = context.contentResolver
            val isUri = imagePathOrUri.startsWith("content://") || imagePathOrUri.startsWith("file://")

            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }

            if (isUri) {
                val uri = Uri.parse(imagePathOrUri)
                resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
            } else {
                BitmapFactory.decodeFile(imagePathOrUri, options)
            }

            options.inSampleSize = calculateInSampleSize(options.outWidth, options.outHeight, reqWidth, reqHeight)
            options.inJustDecodeBounds = false

            val decoded = if (isUri) {
                val uri = Uri.parse(imagePathOrUri)
                resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
            } else {
                BitmapFactory.decodeFile(imagePathOrUri, options)
            } ?: return null

            val rotation = if (isUri) {
                try {
                    val uri = Uri.parse(imagePathOrUri)
                    resolver.openInputStream(uri).use { stream ->
                        if (stream == null) 0 else {
                            val exif = androidx.exifinterface.media.ExifInterface(stream)
                            when (exif.getAttributeInt(
                                androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                                androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
                            )) {
                                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                                else -> 0
                            }
                        }
                    }
                } catch (_: Exception) {
                    0
                }
            } else {
                com.example.smartplantcare.ML.ImageProcessor.readExifRotationDegrees(imagePathOrUri)
            }

            com.example.smartplantcare.ML.ImageProcessor.orientBitmap(decoded, rotation)
        } catch (e: Exception) {
            android.util.Log.e("ImageUtils", "Error loading resized bitmap: $imagePathOrUri", e)
            null
        }
    }

    internal fun calculateInSampleSize(
        outWidth: Int,
        outHeight: Int,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        if (reqWidth <= 0 || reqHeight <= 0 || outWidth <= 0 || outHeight <= 0) {
            return 1
        }
        var inSampleSize = 1
        if (outHeight > reqHeight || outWidth > reqWidth) {
            val halfHeight: Int = outHeight / 2
            val halfWidth: Int = outWidth / 2

            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }



}
