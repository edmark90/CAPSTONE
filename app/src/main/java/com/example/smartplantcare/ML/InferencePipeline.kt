package com.example.smartplantcare.ML

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.example.smartplantcare.data.ClassificationResult
import com.example.smartplantcare.data.PredictionResult.PredictionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Shared disease inference for both camera screens and gallery uploads. */
class InferencePipeline private constructor(context: Context) {
    private val appContext = context.applicationContext
    // Initialize INSIDE runPipeline's error boundary, including missing native libraries.
    private val classifier by lazy { LeafClassifier(appContext) }
    private val inferenceMutex = Mutex()

    data class PipelineResult(
        /** True only for a validated (calibrated-accepted) diagnosis. */
        val isSuccess: Boolean,
        /** True when the prediction is an unvalidated provisional estimate. */
        val isProvisional: Boolean = false,
        val classification: ClassificationResult? = null,
        val predictionResult: PredictionResult? = null,
        val message: String,
        val stepsCompleted: List<String> = emptyList(),
        val debugInfo: Map<String, Any> = emptyMap()
    ) {
        /** The user has a class to display, validated or not. */
        val hasPrediction: Boolean
            get() = predictionResult != null
    }

    suspend fun runPipeline(bitmap: Bitmap, rotationDegrees: Int = 0): PipelineResult =
        withContext(Dispatchers.Default) {
            inferenceMutex.withLock {
                try {
                    val result = classifier.classify(bitmap, rotationDegrees)
                    PipelineResult(
                        isSuccess = result.isAccepted,
                        isProvisional = result.isProvisional,
                        classification = result.classification,
                        predictionResult = result.prediction,
                        message = result.message,
                        stepsCompleted = listOf("Image preprocessing", "Disease classification", "Confidence and margin checks"),
                        debugInfo = mapOf(
                            "diseaseTop1Index" to result.top1Index,
                            "diseaseTop1Confidence" to result.top1Confidence,
                            "diseaseTop2Confidence" to result.top2Confidence,
                            "margin" to result.margin,
                            "isAccepted" to result.isAccepted,
                            "isProvisional" to result.isProvisional,
                            "probabilities" to result.probabilities.toList()
                        )
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ModelAssetsMismatchException) {
                    Log.e(TAG, "Disease model files are from different exports", e)
                    PipelineResult(isSuccess = false, message = "The offline scanner could not start. Please install the updated app and try again.")
                } catch (e: Exception) {
                    Log.e(TAG, "Disease inference failed", e)
                    PipelineResult(isSuccess = false, message = "Unable to analyze this image. Please try another photo.")
                } catch (e: LinkageError) {
                    Log.e(TAG, "The offline model runtime could not be loaded", e)
                    PipelineResult(isSuccess = false, message = "Offline analysis is unavailable on this device. Please update the app.")
                } catch (e: OutOfMemoryError) {
                    Log.e(TAG, "Not enough memory for offline analysis", e)
                    PipelineResult(isSuccess = false, message = "Not enough memory. Close other apps and try again.")
                }
            }
        }

    suspend fun runPipelineFromUri(context: Context, uri: Uri): PipelineResult =
        withContext(Dispatchers.Default) {
            var bitmap: Bitmap? = null
            try {
                bitmap = ImageProcessor.loadBitmapFromUri(context, uri)
                runPipeline(bitmap, rotationDegrees = 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load image", e)
                PipelineResult(isSuccess = false, message = "Failed to process image: ${e.message}")
            } finally {
                bitmap?.let { if (!it.isRecycled) it.recycle() }
            }
        }

    companion object {
        private const val TAG = "InferencePipeline"

        @Volatile
        private var instance: InferencePipeline? = null

        fun getInstance(context: Context): InferencePipeline =
            instance ?: synchronized(this) {
                instance ?: InferencePipeline(context.applicationContext).also { instance = it }
            }

        fun isInitialized(): Boolean = instance != null
    }
}
