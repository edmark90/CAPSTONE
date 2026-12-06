package com.example.smartplantcare.ML

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import org.tensorflow.lite.DataType
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.floor

object ImageProcessor {

    private const val TAG = "ImageProcessor"
    const val MAX_DECODE_EDGE = 1600
    private val RGB_SHIFTS = intArrayOf(16, 8, 0)
    
    /**
     * Decode a gallery URI and apply EXIF orientation so the bitmap is upright.
     * Note: On Android 9+ (API 28+), ImageDecoder automatically applies EXIF orientation,
     * so manual rotation is only needed on API < 28 to avoid double-rotating the image.
     */
    @Throws(Exception::class)
    fun loadBitmapFromUri(context: Context, uri: Uri): Bitmap {
        return try {
            val decoded = decodeBitmap(context, uri)
            val result = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                val orientation = context.contentResolver.openInputStream(uri).use { stream ->
                    if (stream == null) ExifInterface.ORIENTATION_NORMAL else ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
                }
                val oriented = applyExifOrientation(decoded, orientation)
                if (oriented !== decoded && !decoded.isRecycled) {
                    decoded.recycle()
                }
                oriented
            } else {
                decoded
            }
            result
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load bitmap from URI", e)
            throw IllegalArgumentException("Unable to read this image. Choose another photo.", e)
        } catch (e: OutOfMemoryError) {
            throw IllegalStateException("Not enough memory. Close other apps and choose a smaller photo.", e)
        }
    }

    /**
     * Decode an image file from disk and apply EXIF orientation so the bitmap is upright.
     */
    fun loadBitmapFromFile(file: File): Bitmap? = try {
        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeSource(ImageDecoder.createSource(file))
        } else {
            decodeSampled { file.inputStream() }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decoded else {
            val exif = ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
            applyExifOrientation(decoded, exif).also { if (it !== decoded) decoded.recycle() }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to load image file", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.e(TAG, "Insufficient memory to decode image", e)
        null
    }

    /** Keep image buffers below 10 MiB; full photo extent and aspect ratio are retained. */
    internal fun decodedDimensions(width: Int, height: Int): IntArray {
        require(width > 0 && height > 0) { "Invalid or unsupported image" }
        val edge = maxOf(width, height)
        if (edge <= MAX_DECODE_EDGE) return intArrayOf(width, height)
        // Pillow thumbnail chooses the integer size with the closest aspect ratio;
        // flooring both dimensions changes 6000x4000 into 1600x1066 instead of 1600x1067.
        val aspect = width.toDouble() / height
        fun nearestAspect(value: Double, error: (Int) -> Double): Int =
            listOf(floor(value).toInt(), kotlin.math.ceil(value).toInt())
                .minBy { error(it) }.coerceAtLeast(1)
        return if (width >= height) {
            intArrayOf(MAX_DECODE_EDGE, nearestAspect(MAX_DECODE_EDGE / aspect) {
                if (it == 0) 0.0 else kotlin.math.abs(aspect - MAX_DECODE_EDGE.toDouble() / it)
            })
        } else {
            intArrayOf(nearestAspect(MAX_DECODE_EDGE * aspect) {
                kotlin.math.abs(aspect - it.toDouble() / MAX_DECODE_EDGE)
            }, MAX_DECODE_EDGE)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private fun decodeSource(source: ImageDecoder.Source): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val size = decodedDimensions(info.size.width, info.size.height)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        decoder.setTargetSize(size[0], size[1])
    }

    internal fun decodeSampled(openStream: () -> InputStream?): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val headerStream = openStream() ?: throw IllegalArgumentException("Unable to open image")
        headerStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        decodedDimensions(bounds.outWidth, bounds.outHeight) // validate header before allocating
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_DECODE_EDGE) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        }
        val decoded = openStream()?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IllegalArgumentException("Invalid or unsupported image")
        // The legacy decoder samples in powers of two. Return the same target
        // geometry as the notebook/modern decoder, rather than a smaller rectangle.
        val target = decodedDimensions(bounds.outWidth, bounds.outHeight)
        return try {
            if (decoded.width == target[0] && decoded.height == target[1]) decoded else {
                Bitmap.createScaledBitmap(decoded, target[0], target[1], true)
                    .also { if (it !== decoded) decoded.recycle() }
            }
        } catch (e: Throwable) {
            decoded.recycle()
            throw e
        }
    }

    /** RGB [0,1], full image, TF half-pixel bilinear in float before quantization.
     * The model owns the ONLY MobileNetV2 [-1,1] normalization. */
    fun buildModelInput(
        source: Bitmap, rotationDegrees: Int, inputSpec: LeafClassifier.TensorSpec,
        reusableBuffer: ByteBuffer? = null
    ): ByteBuffer {
        val oriented = orientBitmap(source, rotationDegrees)
        var temporary: Bitmap? = null
        try {
            val argb = ensureArgb8888(oriented, recycleSource = false)
            if (argb !== oriented) temporary = argb
            val requiredBytes = ModelConfig.INPUT_WIDTH * ModelConfig.INPUT_HEIGHT * ModelConfig.CHANNELS *
                if (inputSpec.dataType == DataType.FLOAT32) 4 else 1
            val buffer = reusableBuffer?.also {
                require(it.isDirect && it.capacity() == requiredBytes && !it.isReadOnly) { "Invalid input buffer" }
                it.clear()
                it.order(ByteOrder.nativeOrder())
            } ?: allocateInputBuffer(inputSpec.dataType)
            fillInputBuffer(argb, buffer, inputSpec)
            buffer.rewind()
            return buffer
        } finally {
            temporary?.recycle()
            if (oriented !== source) oriented.recycle()
        }
    }

    /** Reject only unusable captures; color is never used as a leaf/species detector. */
    fun qualityIssue(bitmap: Bitmap): String? {
        if (min(bitmap.width, bitmap.height) < 64) return "Image is too small. Move closer and retake the photo."
        var sum = 0.0
        var squares = 0.0
        var count = 0
        val dx = maxOf(1, bitmap.width / 64)
        val dy = maxOf(1, bitmap.height / 64)
        for (y in 0 until bitmap.height step dy) for (x in 0 until bitmap.width step dx) {
            val p = bitmap.getPixel(x, y)
            val l = (0.2126 * (p shr 16 and 255) + 0.7152 * (p shr 8 and 255) + 0.0722 * (p and 255)) / 255
            sum += l; squares += l * l; count++
        }
        val mean = sum / count
        return if (mean < 0.02 || mean > 0.98 || squares / count - mean * mean < 0.000016)
            "Image lacks visible detail. Retake a focused leaf photo in even natural light." else null
    }

    private fun applyExifOrientation(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return source
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /** Apply rotation so pixel layout matches an upright photo (camera sensor / EXIF). */
    fun orientBitmap(source: Bitmap, rotationDegrees: Int): Bitmap {
        val normalizedRotation = ((rotationDegrees % 360) + 360) % 360
        if (normalizedRotation == 0) {
            return source
        }
        val matrix = Matrix().apply { postRotate(normalizedRotation.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /**
     * Center-crop a rectangular bitmap to a 1:1 square so the leaf aspect ratio is preserved
     * and surrounding background outside the square viewfinder is excluded before 224x224 scaling.
     */
    fun centerCropSquare(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        if (width == height || width <= 0 || height <= 0) {
            return source
        }
        val size = min(width, height)
        val xOffset = (width - size) / 2
        val yOffset = (height - size) / 2
        return Bitmap.createBitmap(source, xOffset, yOffset, size, size)
    }

    /** Rotation-only compatibility API for existing upload/image utilities. */
    fun readExifRotationDegrees(filePath: String): Int = try {
        ExifInterface(filePath).rotationDegrees
    } catch (e: Exception) {
        Log.w(TAG, "Could not read EXIF rotation", e)
        0
    }

    fun ensureArgb8888(source: Bitmap, recycleSource: Boolean): Bitmap {
        return if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true).also {
                if (recycleSource) source.recycle()
            }
        }
    }

    private fun decodeBitmap(context: Context, uri: Uri): Bitmap {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeSource(ImageDecoder.createSource(context.contentResolver, uri))
        } else {
            decodeSampled { context.contentResolver.openInputStream(uri) }
        }
    }

    private fun allocateInputBuffer(dataType: DataType): ByteBuffer {
        val elementCount = ModelConfig.INPUT_WIDTH * ModelConfig.INPUT_HEIGHT * ModelConfig.CHANNELS
        val capacity = when (dataType) {
            DataType.FLOAT32 -> elementCount * 4
            DataType.UINT8, DataType.INT8 -> elementCount
            else -> throw IllegalStateException("Unsupported input dtype: $dataType")
        }
        return ByteBuffer.allocateDirect(capacity).order(ByteOrder.nativeOrder())
    }

    private fun fillInputBuffer(bitmap: Bitmap, buffer: ByteBuffer, spec: LeafClassifier.TensorSpec) {
        if (spec.dataType != DataType.FLOAT32) require(spec.scale > 0f && spec.scale.isFinite()) {
            "Invalid input quantization scale"
        }
        val w = bitmap.width
        val h = bitmap.height
        // TF computes the float scale before multiplying the output coordinate.
        // Multiplying first and dividing afterwards changes subpixel rounding.
        val scaleX = w.toFloat() / ModelConfig.INPUT_WIDTH
        val scaleY = h.toFloat() / ModelConfig.INPUT_HEIGHT
        val row0 = IntArray(w)
        val row1 = IntArray(w)
        fun channel(pixel: Int, shift: Int): Float {
            val alpha = (pixel ushr 24) / 255f
            return ((pixel shr shift and 255) * alpha + 255f * (1f - alpha)).roundToInt().toFloat()
        }
        for (y in 0 until ModelConfig.INPUT_HEIGHT) {
            val fy = maxOf(0f, (y + 0.5f) * scaleY - 0.5f)
            val y0 = floor(fy).toInt().coerceAtMost(h - 1)
            val y1 = min(y0 + 1, h - 1)
            val wy = fy - y0
            bitmap.getPixels(row0, 0, w, 0, y0, w, 1)
            bitmap.getPixels(row1, 0, w, 0, y1, w, 1)
            for (x in 0 until ModelConfig.INPUT_WIDTH) {
                val fx = maxOf(0f, (x + 0.5f) * scaleX - 0.5f)
                val x0 = floor(fx).toInt().coerceAtMost(w - 1)
                val x1 = min(x0 + 1, w - 1)
                val wx = fx - x0
                for (shift in RGB_SHIFTS) {
                    val a = channel(row0[x0], shift)
                    val b = channel(row0[x1], shift)
                    val c = channel(row1[x0], shift)
                    val d = channel(row1[x1], shift)
                    val top = a + (b - a) * wx
                    val bottom = c + (d - c) * wx
                    val value = (top + (bottom - top) * wy) / 255f
                    when (spec.dataType) {
                        DataType.FLOAT32 -> buffer.putFloat(value)
                        DataType.UINT8 -> buffer.put((value / spec.scale + spec.zeroPoint).roundToInt().coerceIn(0, 255).toByte())
                        DataType.INT8 -> buffer.put((value / spec.scale + spec.zeroPoint).roundToInt().coerceIn(-128, 127).toByte())
                        else -> error("Unsupported input dtype: ${spec.dataType}")
                    }
                }
            }
        }
    }
}
