package com.example.smartplantcare.ML

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

object ModelLoader {
    @Volatile
    private var interpreter: Interpreter? = null

    @Throws(Exception::class)
    fun getInterpreter(context: Context): Interpreter {
        interpreter?.let { return it }
        return synchronized(this) {
            interpreter ?: try {
                val modelBuffer = loadModelFile(context.applicationContext, ModelConfig.MODEL_FILENAME)
                val options = Interpreter.Options().apply {
                    setNumThreads(4)
                    // CRITICAL FIX: setAllowBufferHandleOutput is for GPU/delegate acceleration
                    // For CPU float32 inference, this should be false to avoid buffer handling issues
                    setAllowBufferHandleOutput(false)
                }
                Interpreter(modelBuffer, options).also { interpreter = it }
            } catch (e: Exception) {
                android.util.Log.e("ModelLoader", "Failed to load model", e)
                throw Exception("Failed to load ML model: ${e.message}", e)
            }
        }
    }

    private fun loadModelFile(context: Context, modelName: String): MappedByteBuffer {
        return try {
            context.assets.openFd(modelName).use { fileDescriptor ->
                FileInputStream(fileDescriptor.fileDescriptor).use { inputStream ->
                    inputStream.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        fileDescriptor.startOffset,
                        fileDescriptor.declaredLength
                    )
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("ModelLoader", "Failed to load model file: $modelName", e)
            throw Exception("Model file not found or corrupted: $modelName", e)
        }
    }

    fun close() {
        synchronized(this) {
            try {
                interpreter?.close()
            } catch (e: Exception) {
                android.util.Log.e("ModelLoader", "Error closing interpreter", e)
            }
            interpreter = null
        }
    }
}