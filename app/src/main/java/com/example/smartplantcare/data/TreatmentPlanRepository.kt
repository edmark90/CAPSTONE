package com.example.smartplantcare.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.smartplantcare.data.local.AppDatabase
import com.example.smartplantcare.data.local.TreatmentPlanDao
import com.example.smartplantcare.data.local.TreatmentPlanEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.smartplantcare.data.PredictionResult.PredictionResult

/**
 * Local offline-first repository for saved plant diagnosis records.
 */
class TreatmentPlanRepository(
    private val context: Context
) {

    private val roomDao: TreatmentPlanDao = AppDatabase.getDatabase(context).treatmentPlanDao()

    /** Save the scanned label, original confidence and optional photo before opening its guide. */
    suspend fun saveScanResult(
        prediction: PredictionResult,
        disease: DiseaseResult,
        image: Bitmap? = null
    ): TreatmentPlan = withContext(Dispatchers.IO) {
        var imagePath = ""
        try {
            imagePath = image?.let { ImageUtils.saveBitmapToInternalStorage(context, it) } ?: ""
            val plan = TreatmentPlan(
                id = generateLocalId(),
                plantName = prediction.className.substringBefore('_'),
                diseaseName = disease.diseaseName,
                className = prediction.className,
                imageUrl = imagePath,
                confidence = prediction.confidence,
                isHealthy = prediction.className.contains("healthy", ignoreCase = true)
            )
            savePlan(plan)
            plan
        } catch (e: Exception) {
            if (imagePath.isNotBlank()) ImageUtils.deleteImage(imagePath)
            throw e
        }
    }

    suspend fun savePlan(plan: TreatmentPlan): String {
        val id = if (plan.id.isBlank()) generateLocalId() else plan.id
        val entity = TreatmentPlanEntity(
            id = id,
            plantName = plan.plantName,
            diseaseName = plan.diseaseName,
            className = plan.className,
            imageUrl = plan.imageUrl,
            startDateMillis = plan.startDateMillis,
            confidence = plan.confidence,
            isHealthy = plan.isHealthy
        )
        roomDao.insertPlan(entity)
        Log.d("TreatmentPlanRepository", "Saved plant record to local database: $id")
        return id
    }

    suspend fun getAllPlans(): List<TreatmentPlan> {
        val entities = roomDao.getAllPlans().first()
        return entities.map { entity ->
            TreatmentPlan(
                id = entity.id,
                plantName = entity.plantName,
                diseaseName = entity.diseaseName,
                className = entity.className,
                imageUrl = entity.imageUrl,
                startDateMillis = entity.startDateMillis,
                confidence = entity.confidence,
                isHealthy = entity.isHealthy
            )
        }
    }

    suspend fun getPlan(id: String): TreatmentPlan? {
        val entity = roomDao.getPlanById(id) ?: return null
        return TreatmentPlan(
            id = entity.id,
            plantName = entity.plantName,
            diseaseName = entity.diseaseName,
            className = entity.className,
            imageUrl = entity.imageUrl,
            startDateMillis = entity.startDateMillis,
            confidence = entity.confidence,
            isHealthy = entity.isHealthy
        )
    }

    suspend fun deletePlan(id: String) {
        val plan = getPlan(id)
        if (plan != null && plan.imageUrl.isNotBlank()) {
            ImageUtils.deleteImage(plan.imageUrl)
        }
        roomDao.deletePlan(id)
        Log.d("TreatmentPlanRepository", "Saved plant record deleted: $id")
    }

    suspend fun deleteAllPlans() {
        val allPlans = runCatching { getAllPlans() }.getOrDefault(emptyList())
        allPlans.forEach { plan ->
            if (plan.imageUrl.isNotBlank()) {
                ImageUtils.deleteImage(plan.imageUrl)
            }
        }
        roomDao.deleteAllPlans()
        Log.d("TreatmentPlanRepository", "All saved plant records deleted")
    }

    private fun generateLocalId(): String {
        return "local_${System.currentTimeMillis()}_${(1000..9999).random()}"
    }
}
