package com.example.smartplantcare.ui.theme.screens.homescreen.plantidentify

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.smartplantcare.ML.DetectionResult
import com.example.smartplantcare.ML.ImageProcessor
import com.example.smartplantcare.ML.InferencePipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Uses the same application-scoped disease pipeline as the main camera. */
class DiseaseDetectionViewModel(context: Context) : ViewModel() {
    private val appContext = context.applicationContext
    private var detectionJob: Job? = null

    var uiState by mutableStateOf<DiseaseDetectionUiState>(DiseaseDetectionUiState.Idle)
        private set

    fun detectDisease(imageFile: File) {
        detectionJob?.cancel()
        uiState = DiseaseDetectionUiState.Scanning
        detectionJob = viewModelScope.launch {
            try {
                // Loading on demand avoids a race with background model initialization.
                val result = withContext(Dispatchers.IO) {
                    var bitmap: Bitmap? = null
                    try {
                        bitmap = ImageProcessor.loadBitmapFromFile(imageFile)
                            ?: throw IllegalArgumentException("Failed to load image")
                        InferencePipeline.getInstance(appContext).runPipeline(bitmap)
                    } finally {
                        bitmap?.let { if (!it.isRecycled) it.recycle() }
                    }
                }
                val classification = result.classification
                uiState = if (classification != null) {
                    DiseaseDetectionUiState.Result(
                        DetectionResult.fromClassification(classification, result.message)
                    )
                } else {
                    DiseaseDetectionUiState.Error(result.message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Disease detection failed", e)
                uiState = DiseaseDetectionUiState.Error("Detection failed: ${e.message}")
            }
        }
    }

    fun resetToIdle() {
        detectionJob?.cancel()
        detectionJob = null
        uiState = DiseaseDetectionUiState.Idle
    }

    // The shared pipeline stays alive when this screen closes. viewModelScope cancels scans.
    companion object {
        private const val TAG = "DiseaseDetectionViewModel"
    }
}

sealed class DiseaseDetectionUiState {
    data object Idle : DiseaseDetectionUiState()
    data object Scanning : DiseaseDetectionUiState()
    data class Result(val detectionResult: DetectionResult) : DiseaseDetectionUiState()
    data class Error(val message: String) : DiseaseDetectionUiState()
}
