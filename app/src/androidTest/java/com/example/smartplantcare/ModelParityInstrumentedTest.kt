package com.example.smartplantcare

import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.smartplantcare.ML.ImageProcessor
import com.example.smartplantcare.ML.LeafClassifier
import com.example.smartplantcare.ML.ModelConfig
import com.example.smartplantcare.ML.ModelLoader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.tensorflow.lite.DataType

/** Fixtures come from the notebook, never from Android's own preprocessing. */
@RunWith(AndroidJUnit4::class)
class ModelParityInstrumentedTest {
    @Test
    fun pythonAndAndroidInputsAndPredictionsAgree() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        val context = instrumentation.targetContext
        val manifest = JSONObject(assets.open("ml_parity/manifest.json").bufferedReader().use { it.readText() })
        val hash = MessageDigest.getInstance("SHA-256").digest(context.assets.open(ModelConfig.MODEL_FILENAME).use { it.readBytes() })
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals("Regenerate fixtures when replacing the model", manifest.getString("model_sha256"), hash)
        // Input values are RGB/255. This floor only absorbs float32 operation-ordering
        // inside TF's ResizeBilinear kernel (backend dependent, ~4e-6 on one pixel of
        // 150k); any resize, channel-order or scaling mistake is >= 1/255 and still fails.
        val inputAtol = maxOf(manifest.getDouble("input_atol").toFloat(), 1e-5f)
        val outputAtol = manifest.getDouble("output_atol").toFloat()
        val timings = mutableListOf<Double>()
        var maxInputDifference = 0f
        var maxOutputDifference = 0f
        var inputDeviationSum = 0.0
        var inputSampleCount = 0L
        ModelLoader.createInterpreter(context).use { interpreter ->
            val tensor = interpreter.getInputTensor(0)
            val params = tensor.quantizationParams()
            val spec = LeafClassifier.TensorSpec(tensor.dataType(), tensor.shape(), params.scale, params.zeroPoint)
            val floatSpec = spec.copy(dataType = DataType.FLOAT32)
            val output = interpreter.getOutputTensor(0)
            val outParams = output.quantizationParams()
            val fixtures = manifest.getJSONArray("fixtures")
            for (i in 0 until fixtures.length()) {
                val fixture = fixtures.getJSONObject(i)
                val bitmap = assets.open("ml_parity/${fixture.getString("image")}").use { BitmapFactory.decodeStream(it) }!!
                try {
                    val expected = ByteBuffer.wrap(assets.open("ml_parity/${fixture.getString("input")}").use { it.readBytes() })
                        .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    val actual = ImageProcessor.buildModelInput(bitmap, 0, floatSpec).asFloatBuffer()
                    assertEquals(expected.remaining(), actual.remaining())
                    var fixtureDifference = 0f
                    while (expected.hasRemaining()) {
                        val delta = kotlin.math.abs(expected.get() - actual.get())
                        fixtureDifference = maxOf(fixtureDifference, delta)
                        inputDeviationSum += delta
                        inputSampleCount++
                    }
                    maxInputDifference = maxOf(maxInputDifference, fixtureDifference)
                    Log.i("ModelParity", "${fixture.getString("image")} maxInputDifference=$fixtureDifference")
                    val input = ImageProcessor.buildModelInput(bitmap, 0, spec)
                    val bytes = ByteBuffer.allocateDirect(output.numBytes()).order(ByteOrder.nativeOrder())
                    repeat(5) { interpreter.run(input, bytes); input.rewind(); bytes.rewind() }
                    repeat(10) {
                        val start = System.nanoTime()
                        interpreter.run(input, bytes)
                        timings += (System.nanoTime() - start) / 1e6
                        input.rewind(); bytes.rewind()
                    }
                    val reference = fixture.getJSONArray("tflite")
                    val keras = fixture.optJSONArray("keras")
                    val values = FloatArray(ModelConfig.NUM_CLASSES) {
                        when (output.dataType()) {
                            DataType.FLOAT32 -> bytes.float
                            DataType.UINT8 -> ((bytes.get().toInt() and 255) - outParams.zeroPoint) * outParams.scale
                            DataType.INT8 -> (bytes.get().toInt() - outParams.zeroPoint) * outParams.scale
                            else -> error("Unsupported output type")
                        }
                    }
                    // The shipped graph is the exported TFLite file, so Python and Android
                    // TFLite must agree tightly. The Keras float32 graph is only a reference:
                    // for float16 exports the artifact's own Keras-to-TFLite gap can exceed
                    // its declared tolerance, so bound Android by |android-tflite| + |tflite-keras|.
                    val kerasSelfDelta = if (keras == null) 0.0 else
                        (0 until reference.length()).maxOf {
                            kotlin.math.abs(keras.getDouble(it) - reference.getDouble(it))
                        }
                    val kerasTolerance = maxOf(
                        manifest.optDouble("keras_output_atol", outputAtol.toDouble()),
                        kerasSelfDelta + outputAtol
                    ).toFloat()
                    for (c in values.indices) {
                        maxOutputDifference = maxOf(maxOutputDifference,
                            kotlin.math.abs(reference.getDouble(c).toFloat() - values[c]))
                        assertEquals("Python/Android probability mismatch", reference.getDouble(c).toFloat(), values[c], outputAtol)
                        if (keras != null) assertEquals("Keras/Android probability mismatch", keras.getDouble(c).toFloat(), values[c],
                            kerasTolerance)
                    }
                    val expectedWinner = values.indices.maxBy { reference.getDouble(it) }
                    val sorted = values.indices.sortedByDescending { reference.getDouble(it) }
                    // Near ties can swap under floating-point kernels; compare score vectors first.
                    if (reference.getDouble(sorted[0]) - reference.getDouble(sorted[1]) > 2 * outputAtol)
                        assertEquals(expectedWinner, values.indices.maxBy { values[it] })
                } finally { bitmap.recycle() }
            }
        }
        assertTrue("RGB/resize/normalization mismatch: max difference=$maxInputDifference, allowed=$inputAtol", maxInputDifference <= inputAtol)
        // Guards against a systematic shift that a max-only check could hide.
        val meanInputDifference = inputDeviationSum / inputSampleCount
        assertTrue("Systematic RGB/resize/normalization drift: mean difference=$meanInputDifference",
            meanInputDifference <= 1e-7)
        timings.sort()
        Log.i("ModelParity", "Android warm invoke median=${timings[timings.size / 2]}ms p95=${timings[(timings.size * .95).toInt()]}ms")
        Log.i("ModelParity", "maxInputDifference=$maxInputDifference maxOutputDifference=$maxOutputDifference")
    }
}
