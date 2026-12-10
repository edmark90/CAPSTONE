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
import com.example.smartplantcare.ML.ModelLoader
import com.example.smartplantcare.data.ClassificationResult
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises model loading, Android preprocessing and the shared scan paths, not accuracy. */
@RunWith(AndroidJUnit4::class)
class SingleModelPipelineInstrumentedTest {
    @Test
    fun legacyDecoderPreservesDetailInsteadOfUpscalingAnUndersampledPhoto() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = Bitmap.createBitmap(2001, 1334, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(source.width * source.height) { i ->
            val x = i % source.width
            val y = i / source.width
            Color.rgb((x * 37 + y * 17) % 256, (x * 13 + y * 47) % 256, (x + y * 53) % 256)
        }
        source.setPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        val file = File.createTempFile("legacy-detail-", ".png", context.cacheDir)
        try {
            file.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val expected = Bitmap.createScaledBitmap(source, 1600, 1067, true)
            val actual = ImageProcessor.decodeSampled { file.inputStream() }
            try {
                assertTrue("A just-over-limit image must be reduced from its original pixels", expected.sameAs(actual))
                assertTrue(actual.allocationByteCount <= 1600 * 1600 * 4)
            } finally { expected.recycle(); actual.recycle() }
        } finally { source.recycle(); file.delete() }
    }

    @Test
    fun hardwareAndSoftwareBitmapsProduceTheSameScoresWithoutRecyclingTheCaller() {
        if (android.os.Build.VERSION.SDK_INT < 28) return
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bytes = instrumentation.context.assets.open("ml_parity/class_00.png").use { it.readBytes() }
        val hardware = android.graphics.ImageDecoder.decodeBitmap(
            android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
        ) { decoder, _, _ -> decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_HARDWARE }
        val software = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val classifier = LeafClassifier(instrumentation.targetContext)
        try {
            assertEquals(Bitmap.Config.HARDWARE, hardware.config)
            val expected = classifier.classify(software)
            val actual = classifier.classify(hardware)
            assertTrue("Hardware quality check must reach inference", actual.top1Index >= 0)
            assertArrayEquals(expected.probabilities, actual.probabilities, 1e-6f)
            assertEquals(expected.classification, actual.classification)
            assertFalse(hardware.isRecycled)
            assertFalse(software.isRecycled)
        } finally { classifier.cleanup(); hardware.recycle(); software.recycle() }
    }

    @Test
    fun largePhotoGeometryMatchesNotebookForModernAndLegacyDecoders() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = Bitmap.createBitmap(2001, 1334, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.GREEN)
        val file = File.createTempFile("thumbnail-geometry-", ".jpg", context.cacheDir)
        try {
            file.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            val legacy = ImageProcessor.decodeSampled { file.inputStream() }
            try {
                assertEquals(1600, legacy.width)
                assertEquals(1067, legacy.height)
            } finally { legacy.recycle() }
            for (orientation in listOf(1, 6, 7)) {
                ExifInterface(file.absolutePath).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                    saveAttributes()
                }
                val camera = ImageProcessor.loadBitmapFromFile(file)!!
                val gallery = ImageProcessor.loadBitmapFromUri(context, Uri.fromFile(file))
                try {
                    assertEquals(if (orientation == 1) 1600 else 1067, camera.width)
                    assertEquals(if (orientation == 1) 1067 else 1600, camera.height)
                    assertTrue("Camera and gallery must decode identical pixels", camera.sameAs(gallery))
                } finally { camera.recycle(); gallery.recycle() }
            }
        } finally { source.recycle(); file.delete() }
    }

    @Test
    fun reusedInputBuffersAndConcurrentScansPreserveScoresAndAcceptance() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val assets = instrumentation.context.assets
        val bitmaps = listOf("class_00.png", "class_21.png").map { name ->
            assets.open("ml_parity/$name").use { BitmapFactory.decodeStream(it) }!!
        }
        val classifier = LeafClassifier(context)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val expected = bitmaps.map { classifier.classify(it) }
            val jobs = (0 until 12).map { index ->
                executor.submit<LeafClassifier.Result> { classifier.classify(bitmaps[index % 2]) }
            }
            jobs.forEachIndexed { index, job ->
                val result = job.get(30, TimeUnit.SECONDS)
                val reference = expected[index % 2]
                assertArrayEquals(reference.probabilities, result.probabilities, 0f)
                assertEquals(reference.isAccepted, result.isAccepted)
                assertEquals(reference.prediction, result.prediction)
                assertFalse(bitmaps[index % 2].isRecycled)
            }
        } finally {
            executor.shutdownNow()
            executor.awaitTermination(30, TimeUnit.SECONDS)
            classifier.cleanup()
            bitmaps.forEach { it.recycle() }
        }
    }

    @Test
    fun bufferReusePreservesEveryRgbValueAndReturnsIndependentResults() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ModelLoader.createInterpreter(context).use { interpreter ->
            val tensor = interpreter.getInputTensor(0)
            val params = tensor.quantizationParams()
            val spec = LeafClassifier.TensorSpec(tensor.dataType(), tensor.shape(), params.scale, params.zeroPoint)
            val bitmap = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
            try {
                bitmap.setPixels(intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.WHITE, Color.BLACK,
                    Color.rgb(12, 34, 56)), 0, 3, 0, 0, 3, 2)
                val first = ImageProcessor.buildModelInput(bitmap, 0, spec)
                val expected = FloatArray(first.asFloatBuffer().remaining())
                first.asFloatBuffer().get(expected)
                bitmap.eraseColor(Color.BLUE)
                val reused = ImageProcessor.buildModelInput(bitmap, 0, spec, first)
                assertSame(first, reused)
                val values = reused.asFloatBuffer()
                while (values.hasRemaining()) {
                    assertEquals(0f, values.get(), 0f)
                    assertEquals(0f, values.get(), 0f)
                    assertEquals(1f, values.get(), 0f)
                }
                assertTrue("The previous snapshot must retain its red channel", expected[0] > 0.9f)
            } finally { bitmap.recycle() }
        }
    }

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
            assertEquals(camera.hasPrediction, camera.predictionResult != null)
            assertEquals(camera.isSuccess, camera.classification is ClassificationResult.Accepted)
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
