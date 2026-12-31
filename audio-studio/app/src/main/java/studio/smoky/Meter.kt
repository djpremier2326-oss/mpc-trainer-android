package studio.smoky

import kotlin.math.*

internal fun dbfs(value: Double): Double = if (value > 0) 20 * log10(value) else Double.NEGATIVE_INFINITY

internal data class Readings(
    val peak: Double,
    val rms: Double,
    val correlation: Double,
    val integrated: Double? = null,
    val interpolatedPeak: Double? = null,
)

private class Levels {
    private var peak = 0.0
    private var ll = 0.0
    private var rr = 0.0
    private var lr = 0.0
    private var count = 0L

    fun push(l: Double, r: Double) {
        peak = max(peak, max(abs(l), abs(r)))
        ll += l*l
        rr += r*r
        lr += l*r
        count++
    }

    fun read() = Readings(
        dbfs(peak),
        dbfs(sqrt((ll + rr) / (2 * max(1L, count)))),
        if (ll > 0 && rr > 0) (lr / sqrt(ll * rr)).coerceIn(-1.0, 1.0) else 0.0,
    )
}

// BS.1770 K-weighting coefficients for the session rate (48 kHz), one state per channel.
private class KWeight {
    private var s1 = 0.0
    private var s2 = 0.0
    private var h1 = 0.0
    private var h2 = 0.0

    fun energy(x: Double): Double {
        val shelf = 1.53512485958697*x + s1
        s1 = -2.69169618940638*x + 1.69065929318241*shelf + s2
        s2 = 1.19839281085285*x - 0.73248077421585*shelf
        val out = shelf + h1
        h1 = -2*shelf + 1.99004745483398*out + h2
        h2 = shelf - 0.99007225036621*out
        return out*out
    }
}

/** Inter-sample peak estimate via three fractional delays in addition to the original sample.
 * Normalized 12-tap Lanczos FIR. This is an estimate, not a certified compliance meter.
 */
private class Interpolator {
    companion object {
        const val N = 12
        private fun sinc(x: Double) = if (x == 0.0) 1.0 else sin(PI*x)/(PI*x)
        private val weights = Array(3) { phase ->
            val kernel = DoubleArray(N) { i ->
                val x = i - (N / 2 - 1) - (phase + 1) / 4.0
                sinc(x) * sinc(x / (N/2))
            }
            val sum = kernel.sum()
            DoubleArray(N) { kernel[it] / sum }
        }
    }

    private val history = DoubleArray(N*2)
    private var index = 0
    var peak = 0.0
        private set

    fun push(x: Double) {
        peak = max(peak, abs(x))
        history[index] = x
        history[index + N] = x
        if (++index == N) index = 0
        for (k in weights) {
            var value = 0.0
            for (i in 0 until N) value += k[i] * history[index+i]
            peak = max(peak, abs(value))
        }
    }
}

/** Streaming whole-mix analyzer. Excludes silent and quiet windows with the two BS.1770 gates. */
internal class Loudness {
    private val levels = Levels()
    private val left = KWeight()
    private val right = KWeight()
    private val leftPeak = Interpolator()
    private val rightPeak = Interpolator()
    private val energies = ArrayList<Double>()
    private val blocks = DoubleArray(4)
    private var offset = 0
    private var index = 0
    private var filled = 0
    private val step = RATE / 10

    fun feed(stereo: FloatArray, frames: Int) {
        for (i in 0 until frames) {
            val l = stereo[2*i].toDouble()
            val r = stereo[2*i+1].toDouble()
            levels.push(l, r)
            leftPeak.push(l)
            rightPeak.push(r)
            blocks[index] += left.energy(l) + right.energy(r)
            if (++offset == step) {
                offset = 0
                filled = min(4, filled + 1)
                if (filled == 4) {
                    val energy = blocks.sum() / (4 * step)
                    if (energy > 1.172465304582298e-7) energies.add(energy)
                }
                index = (index + 1) % 4
                blocks[index] = 0.0
            }
        }
    }

    fun finish(): Readings {
        repeat(Interpolator.N) { leftPeak.push(0.0); rightPeak.push(0.0) }
        val integrated = if (energies.isEmpty()) null else {
            val gate = energies.average() * 0.1
            var total = 0.0
            var count = 0
            for (energy in energies) if (energy > gate) {
                total += energy
                count++
            }
            -0.691 + 10 * log10(total / count)
        }
        return levels.read().copy(
            integrated = integrated,
            interpolatedPeak = dbfs(max(leftPeak.peak, rightPeak.peak))
        )
    }
}

/** Hann-windowed FFT. Combine channel powers rather than cancelling anti-phase signals. */
internal class Spectrum {
    companion object {
        const val BINS = 40
        private const val N = 1024
        private val window = DoubleArray(N) { i -> 0.5 - 0.5 * cos(2 * PI * i / N) }
        private val cosine = DoubleArray(N / 2) { cos(-2 * PI * it / N) }
        private val sine = DoubleArray(N / 2) { sin(-2 * PI * it / N) }
        private val order = IntArray(N) { Integer.reverse(it) ushr 22 }
        private val bands = IntArray(N/2) { k ->
            val hz = max(1, k) * RATE.toDouble() / N
            (ln(hz/40.0) / ln(500.0) * BINS).toInt().coerceIn(0, BINS-1)
        }
    }
    private val re = DoubleArray(N)
    private val im = DoubleArray(N)
    private val power = DoubleArray(N / 2)

    fun measure(data: FloatArray): Pair<Readings, FloatArray> {
        val levels = Levels()
        for (i in 0 until data.size / 2) levels.push(data[2*i].toDouble(), data[2*i+1].toDouble())
        power.fill(0.0)
        for (channel in 0..1) {
            for (i in 0 until N) {
                re[order[i]] = (data.getOrNull(2*i+channel) ?: 0f) * window[i]
                im[i] = 0.0
            }
            var stride = 1
            while (stride < N) {
                for (j in 0 until stride) {
                    val k = j * (N/2) / stride
                    var a = j
                    while (a < N) {
                        val b = a + stride
                        val x = cosine[k] * re[b] - sine[k] * im[b]
                        val y = cosine[k] * im[b] + sine[k] * re[b]
                        re[b] = re[a] - x
                        im[b] = im[a] - y
                        re[a] += x
                        im[a] += y
                        a += stride * 2
                    }
                }
                stride *= 2
            }
            for (i in power.indices) power[i] += (re[i]*re[i] + im[i]*im[i]) * (8.0 / (N*N))
        }
        val bars = FloatArray(BINS)
        for (i in 1 until power.size) {
            val amp = (1 + dbfs(sqrt(power[i])) / 80).toFloat().coerceIn(0f, 1f)
            bars[bands[i]] = max(bars[bands[i]], amp)
        }
        return levels.read() to bars
    }
}

internal data class Match(val gainA: Float, val gainB: Float, val target: Double)

/** Attenuate only. Match both programs while leaving 1 dB above their measured true peaks. */
internal fun matchLevels(a: Readings, b: Readings): Match? {
    val la = a.integrated ?: return null
    val lb = b.integrated ?: return null
    val target = min(
        la - max(0.0, (a.interpolatedPeak ?: a.peak) + 1),
        lb - max(0.0, (b.interpolatedPeak ?: b.peak) + 1)
    )
    return Match(10.0.pow((target-la)/20).toFloat(), 10.0.pow((target-lb)/20).toFloat(), target)
}
