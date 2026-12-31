package studio.smoky

import java.io.Closeable
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Owned by one I/O worker from open() through close(). All lengths are in frames. */
object Native {
    init { System.loadLibrary("smoky") }

    external fun open(
        record: Boolean,
        inputId: Int = 0,
        outputId: Int = 0,
        bufferFrames: Int = 512,
        rate: Int = 48000
    ): Int
    /** Enable only with headphones, after open and before start. */
    external fun setMonitor(enabled: Boolean)
    external fun start(): Int
    external fun write(stereo: FloatArray, frames: Int, offset: Int = 0): Int
    external fun read(mono: FloatArray, frames: Int): Int
    external fun played(): Long
    external fun error(): Int
    external fun xruns(): Int
    external fun inputId(): Int
    external fun outputId(): Int
    /** Positive = discard this many initial input frames. Zero if timestamps unavailable. */
    external fun latency(): Int
    external fun close()

    external fun allocate(rate: Int): Long
    external fun process(handle: Long, stereo: FloatArray, frames: Int, parameters: FloatArray): Float
    external fun release(handle: Long)
}

/** A zero threshold disables the compressor or gate. EQ gains are dB, times ms, frequencies Hz. */
@Serializable
data class Fx(
    val bypass: Boolean = false,
    val eqDb: Float = 0f,
    val eqHz: Float = 1500f,
    val eqQ: Float = 1f,
    val threshold: Float = 0f,
    val ratio: Float = 4f,
    val reverb: Float = 0f,
    val delay: Float = 0f,
    val delayMs: Float = 300f,
    val drive: Float = 0f,
    val limiter: Boolean = false,
    val mix: Float = 1f,
    val hpHz: Float = 0f,
    val lpHz: Float = 0f,
    val gate: Float = 0f,
    val chorus: Float = 0f,
    val crush: Float = 0f,
    val width: Float = 1f,
    val ceiling: Float = -0.5f,
    val wow: Float = 0f,
    val tremolo: Float = 0f,
    val lowDb: Float = 0f,
    val highDb: Float = 0f,
    val notch: Float = 0f,
    val attack: Float = 8f,
    val release: Float = 125f,
    val deEss: Float = 0f,
    val punch: Float = 0f,
    val bands: Float = 0f,
    val driveType: Int = 0,
    val modulation: Int = 0,
    val speed: Float = 0.65f,
    val room: Int = 0,
    val echo: Int = 0,
    val feedback: Float = 0.32f,
    val polarity: Boolean = false,
    val graphic: List<Float> = emptyList(),
    val expansion: Float = 0f,
    val denoise: Float = 0f,
    val hiss: Float = 0f,
    val vinyl: Float = 0f,
    val decimation: Float = 0f,
    val doubler: Float = 0f,
    val harmony: Float = 0f,
    val interval: Float = 7f,
    val tune: Float = 0f,
    val root: Int = 0,
    val scale: Int = 0,
    val formant: Float = 0f,
) {
    // Wire order matches Parameter in Dsp.h. Generated once on the edit thread.
    @Transient
    internal val packed = floatArrayOf(
        if (bypass) 1f else 0f, eqDb, eqHz, eqQ, threshold, ratio, reverb, delay, delayMs, drive,
        if (limiter) 1f else 0f, mix, hpHz, lpHz, gate, chorus, crush, width, ceiling, wow, tremolo,
        lowDb, highDb, notch, attack, release, deEss, punch, bands, driveType.toFloat(),
        modulation.toFloat(), speed, room.toFloat(), echo.toFloat(), feedback,
        if (polarity) 1f else 0f,
        *FloatArray(8) { graphic.getOrNull(it) ?: 0f },
        expansion, denoise, hiss, vinyl, decimation, doubler, harmony, interval, tune,
        root.toFloat(), scale.toFloat(), formant
    )
}

/** Independent per-channel state. Used on a render worker, never on AAudio's callback thread. */
class Dsp(rate: Int = 48000) : Closeable {
    private var handle = Native.allocate(rate).also { check(it != 0L) }
    fun process(stereo: FloatArray, frames: Int, fx: Fx): Float {
        check(handle != 0L)
        require(frames in 0..stereo.size / 2)
        return Native.process(handle, stereo, frames, fx.packed)
    }

    override fun close() {
        Native.release(handle)
        handle = 0L
    }
}
