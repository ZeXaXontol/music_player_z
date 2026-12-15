package com.music.bitchord.playback.smart

object WhisperSpectrogram {
    val available: Boolean get() = NativeAnalysisLibrary.available
    val mels: Int by lazy { if (available) nativeMelCount() else 80 }
    val frames: Int by lazy { if (available) nativeFrameCount() else 3000 }
    val sampleRate: Int by lazy { if (available) nativeSampleRate() else 16_000 }

    data class Mel(val values: FloatArray, val mels: Int, val frames: Int)

    fun compute(samples: FloatArray, rate: Double = sampleRate.toDouble()): Mel? {
        if (!available || samples.isEmpty()) return null
        val values = nativeCompute(samples, rate.toDouble())
        if (values.size != mels * frames) return null
        return Mel(values, mels, frames)
    }

    @JvmStatic private external fun nativeCompute(samples: FloatArray, sampleRate: Double): FloatArray
    @JvmStatic private external fun nativeFrameCount(): Int
    @JvmStatic private external fun nativeMelCount(): Int
    @JvmStatic private external fun nativeSampleRate(): Int
}
