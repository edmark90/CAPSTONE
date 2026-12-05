package com.example.smartplantcare

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.smartplantcare.ML.ImageProcessor
import com.example.smartplantcare.ML.InferencePipeline
import com.example.smartplantcare.ML.LeafClassifier
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises model loading, Android preprocessing and the shared scan paths, not accuracy. */
@RunWith(AndroidJUnit4::class)
class SingleModelPipelineInstrumentedTest {
    @Test
    fun fileAndGalleryHonorAllEightExifOrientations() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(80, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) for (x in 0 until 80)
            bitmap.setPixel(x, y, Color.rgb(x * 3, y * 3, (x + y) % 256))
        val file = File.createTempFile("exif-orientation-", ".jpg", context.cacheDir)
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
            val reference = BitmapFactory.decodeFile(file.absolutePath)
            val corners = listOf(0 to 0, 79 to 0, 79 to 63, 0 to 63)
            // Which original corner becomes the top-left after orientation?
            val expected = listOf(0, 1, 2, 3, 0, 3, 2, 1)
            for (orientation in 1..8) {
                ExifInterface(file.absolutePath).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString()); saveAttributes()
                }
                val fromFile = ImageProcessor.loadBitmapFromFile(file)!!
                val gallery = ImageProcessor.loadBitmapFromUri(context, Uri.fromFile(file))
                try {
                    assertEquals(if (orientation >= 5) 64 else 80, fromFile.width)
                    assertEquals(if (orientation >= 5) 80 else 64, fromFile.height)
                    val (x, y) = corners[expected[orientation - 1]]
                    val target = reference.getPixel(x, y)
                    // JPEG decoders can differ slightly; geometry must still match.
                    for (channel in listOf(Color::red, Color::green, Color::blue)) {
                        assertEquals(channel(target).toFloat(), channel(fromFile.getPixel(0, 0)).toFloat(), 3f)
                        assertEquals(channel(target).toFloat(), channel(gallery.getPixel(0, 0)).toFloat(), 3f)
                    }
                } finally { fromFile.recycle(); gallery.recycle() }
            }
            reference.recycle()
        } finally { bitmap.recycle(); file.delete() }
    }

    @Test
    fun cameraFileAndGalleryUseTheSameSingleModel() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(listOf("model_int8.tflite"), context.assets.list("")!!.filter { it.endsWith(".tflite") })
        val pipeline = InferencePipeline.getInstance(context)
        assertSame(pipeline, InferencePipeline.getInstance(context))
        val bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(320 * 240) { index ->
            val x = index % 320
            val y = index / 320
            Color.rgb(x % 256, y % 256, (x + y) % 256)
        }
        bitmap.setPixels(pixels, 0, 320, 0, 0, 320, 240)
        val file = File.createTempFile("single-model-", ".png", context.cacheDir)
        var decoded: Bitmap? = null
        try {
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val camera = pipeline.runPipeline(bitmap)
            assertNotNull("Model inference must produce a classification", camera.classification)
            assertEquals(22, (camera.debugInfo.getValue("probabilities") as List<*>).size)
            assertEquals(camera.isSuccess, camera.predictionResult != null)
            assertFalse("The caller owns its camera bitmap", bitmap.isRecycled)

            decoded = ImageProcessor.loadBitmapFromFile(file)
            assertNotNull(decoded)
            val fromFile = pipeline.runPipeline(decoded!!)
            val gallery = pipeline.runPipelineFromUri(context, Uri.fromFile(file))
            assertEquals(camera.classification, fromFile.classification)
            assertEquals(camera.classification, gallery.classification)
            assertEquals(camera.debugInfo["probabilities"], fromFile.debugInfo["probabilities"])
            assertEquals(camera.debugInfo["probabilities"], gallery.debugInfo["probabilities"])

            // Disposing another classifier must not invalidate the shared camera pipeline.
            LeafClassifier(context).cleanup()
            val repeated = pipeline.runPipeline(bitmap)
            assertEquals(camera.classification, repeated.classification)
        } finally {
            decoded?.let { if (!it.isRecycled) it.recycle() }
            bitmap.recycle()
            file.delete()
        }
    }
}
