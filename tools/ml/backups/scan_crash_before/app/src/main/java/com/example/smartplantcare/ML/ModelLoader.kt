package com.example.smartplantcare.ML

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.channels.FileChannel

/** Creates an interpreter owned by its classifier; the pipeline shares that classifier. */
object ModelLoader {
    fun createInterpreter(context: Context): Interpreter {
        val modelBuffer = context.applicationContext.assets.openFd(ModelConfig.MODEL_FILENAME).use { fd ->
            FileInputStream(fd.fileDescriptor).use { stream ->
                stream.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
        val options = Interpreter.Options().apply {
            setNumThreads(AIConfig.TFLITE_NUM_THREADS)
            setAllowBufferHandleOutput(false)
        }
        return Interpreter(modelBuffer, options)
    }
}
