package com.pintagrama.transcribe

import android.content.Context
import com.pintagrama.core.audio.ActivationModel
import com.pintagrama.core.audio.BasicPitch
import com.pintagrama.core.audio.ModelOutput
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Spotify's Basic Pitch network running on the phone with TensorFlow Lite. The model file lives in the app's
 * assets; nothing leaves the device. Input: one window of [BasicPitch.WINDOW_SAMPLES] samples at 22.05 kHz.
 * Outputs: contour (264 bins), notes and onsets (88 keys), 172 frames each.
 */
class TfliteBasicPitch(context: Context) : ActivationModel, Closeable {
    private val interpreter: Interpreter
    private val noteIndex: Int
    private val onsetIndex: Int
    private val shapes: List<IntArray>

    init {
        val fd = context.assets.openFd(MODEL_ASSET)
        val mapped = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        interpreter = Interpreter(mapped, Interpreter.Options().setNumThreads(2))
        val count = interpreter.outputTensorCount
        shapes = List(count) { interpreter.getOutputTensor(it).shape() }
        // The tensors are named after the network's outputs: ":0" contour, ":1" notes, ":2" onsets. If the names are
        // not available the order seen when the model was inspected is used (onsets, notes, contour).
        fun indexOfSuffix(suffix: String) = (0 until count).firstOrNull { interpreter.getOutputTensor(it).name().endsWith(suffix) }
        noteIndex = indexOfSuffix(":1") ?: 1
        onsetIndex = indexOfSuffix(":2") ?: 0
        require(shapes[noteIndex].last() == BasicPitch.N_PITCHES && shapes[onsetIndex].last() == BasicPitch.N_PITCHES) {
            "El modelo de Basic Pitch no tiene el formato esperado"
        }
    }

    override fun run(window: FloatArray): ModelOutput {
        require(window.size == BasicPitch.WINDOW_SAMPLES) { "Ventana de audio de tamaño incorrecto" }
        val input = ByteBuffer.allocateDirect(4 * window.size).order(ByteOrder.nativeOrder())
        for (v in window) input.putFloat(v)
        input.rewind()

        val outputs = HashMap<Int, Any>()
        for (i in shapes.indices) outputs[i] = Array(1) { Array(shapes[i][1]) { FloatArray(shapes[i][2]) } }
        interpreter.runForMultipleInputsOutputs(arrayOf<Any>(input), outputs)

        @Suppress("UNCHECKED_CAST")
        fun frames(index: Int) = (outputs.getValue(index) as Array<Array<FloatArray>>)[0]
        return ModelOutput(note = frames(noteIndex), onset = frames(onsetIndex))
    }

    override fun close() = interpreter.close()

    companion object {
        const val MODEL_ASSET = "models/nmp.tflite"
    }
}
