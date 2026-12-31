package studio.smoky

import java.io.File
import kotlin.math.*

/** Peak normalization on the selected source range only. Fades and source bytes are untouched. */
fun Clip.normalized(dir: File): Clip {
    var peak = 0f
    val data = FloatArray(BLOCK * 2)
    Sources(dir).use { pool ->
        var cursor = 0L
        while (cursor < length) {
            val n = min(BLOCK.toLong(), length - cursor).toInt()
            pool.read(source, offset + cursor, n, data)
            for (i in 0 until n) {
                val left = data[2 * i]
                val right = data[2 * i + 1]
                val magnitude = when (channel) {
                    1 -> abs(left)
                    2 -> abs(right)
                    3 -> abs((left + right) * .5f)
                    else -> max(abs(left), abs(right))
                }
                peak = max(peak, magnitude)
            }
            cursor += n
        }
    }
    return if (peak == 0f) this else copy(gain = (-1f - 20f * log10(peak)).coerceAtMost(60f))
}

/**
 * Detect onsets using fast/slow level contrast. In silence mode, strip only runs below
 * -45 dB lasting at least 180 ms, retaining 20 ms of room tone at each edge.
 */
fun Clip.slice(dir: File, silence: Boolean = false): List<Clip> {
    val hop = RATE / 100
    val samples = FloatArray(hop * 2)
    val result = mutableListOf<Clip>()
    var segment = 0L
    var quietSince = -1L
    var average = 0f
    var previous = 0f
    fun append(until: Long) {
        if (until <= segment) return
        val part = trim(start + segment, start + until)
        result.add(part.copy(
            id = if (result.isEmpty()) id else uid(),
            fadeIn = if (segment == 0L) part.fadeIn else if (silence) min(120L, part.length) else 0,
            fadeOut = if (until == length) part.fadeOut else if (silence) min(120L, part.length) else 0,
        ))
    }
    Sources(dir).use { pool ->
        var cursor = 0L
        while (cursor < length) {
            val n = min(hop.toLong(), length - cursor).toInt()
            pool.read(source, offset + if (reverse) length - cursor - n else cursor, n, samples)
            var peak = 0f
            for (i in 0 until n * 2) peak = max(peak, abs(samples[i]))
            if (silence) {
                if (peak < .0056234f) {
                    if (quietSince < 0L) quietSince = cursor
                } else {
                    if (quietSince >= 0L && cursor - quietSince >= hop * 18) {
                        if (quietSince > segment) append(quietSince + 2 * hop)
                        segment = cursor - 2 * hop
                    }
                    quietSince = -1L
                }
            } else if (cursor - segment >= hop * 7 && peak > max(.03f, average * 1.8f) && peak > previous * 1.5f) {
                append(cursor)
                segment = cursor
            }
            previous = peak
            average += .12f * (peak - average)
            cursor += n
        }
    }
    if (silence && quietSince >= 0 && length - quietSince >= 18 * hop) {
        if (quietSince > segment) append(quietSince + 2 * hop)
    } else append(length)
    return result.ifEmpty { listOf(this) }
}

/**
 * Offline waveform-similarity overlap/add. The analysis hop follows speed and the
 * intra-grain read rate follows pitch. A shared stereo lag avoids image drift.
 * This is best suited to short rhythm and voice material.
 */
fun Clip.stretch(dir: File, speed: Float, semitones: Float): Clip {
    require(speed in .5f..2f && semitones in -12f..12f && length > 0)
    if (speed == 1f && semitones == 0f) return this
    val target = uid()
    val duration = max(1L, (length / speed.toDouble()).roundToLong())
    val pitch = 2.0.pow(semitones / 12.0)
    val hop = 512
    val search = 160
    val half = 6
    val width = 2 * (hop + search)
    val raw = FloatArray((width * 2 + half * 2 + 2) * 2)
    val sampled = FloatArray(width * 2)
    val readBuf = FloatArray(BLOCK * 2)
    val output = FloatArray(hop * 2)
    val prev = FloatArray(hop * 2)
    val window = FloatArray(hop) { (.5 - .5 * cos(PI * it / hop)).toFloat() }
    val cutoff = min(1.0, 1.0 / pitch)
    val kernels = Array(256) { phase ->
        val weights = FloatArray(half * 2) {
            val x = it - half + 1 - phase / 256.0
            (if (x == 0.0) cutoff else sin(PI * cutoff * x) / (PI * x) * (.5 + .5 * cos(PI * x / half))).toFloat()
        }
        val sum = weights.sum()
        for (i in weights.indices) weights[i] /= sum
        weights
    }
    sourceFile(dir, target).atomicWrite { stream ->
        val writer = PcmWriter(stream)
        Sources(dir).use { pool ->
            while (writer.length < duration) {
                val pos = writer.length
                val origin = pos * speed.toDouble() - search * pitch
                val base = floor(origin).toLong() - half
                val first = max(0L, base)
                val last = min(length, base + raw.size / 2)
                raw.fill(0f)
                var at = first
                while (at < last) {
                    val count = min(last - at, BLOCK.toLong()).toInt()
                    pool.read(source, offset + at, count, readBuf)
                    readBuf.copyInto(raw, ((at - base) * 2).toInt(), 0, count * 2)
                    at += count
                }
                for (j in 0 until width) {
                    val x = origin - base + j * pitch
                    val center = x.toInt()
                    val weights = kernels[((x - center) * 256).toInt()]
                    var l = 0f
                    var r = 0f
                    for (k in weights.indices) {
                        val idx = 2 * (center - half + 1 + k)
                        l += raw[idx] * weights[k]
                        r += raw[idx + 1] * weights[k]
                    }
                    sampled[2 * j] = l
                    sampled[2 * j + 1] = r
                }
                var best = search
                if (pos > 0) {
                    var score = Double.NEGATIVE_INFINITY
                    for (lag in 0..2 * search) {
                        var energy = 1e-8
                        var cross = 0.0
                        for (j in 0 until hop step 8) {
                            for (c in 0..1) {
                                val x = sampled[2 * (j + lag) + c]
                                energy += x * x
                                cross += prev[2 * j + c] * x
                            }
                        }
                        val match = cross / sqrt(energy) - .00005 * abs(lag - search)
                        if (match > score) {
                            score = match
                            best = lag
                        }
                    }
                }
                for (j in output.indices) {
                    val amount = if (pos == 0L) 1f else window[j / 2]
                    output[j] = prev[j] * (1f - amount) + sampled[2 * best + j] * amount
                    prev[j] = sampled[2 * (best + hop) + j]
                }
                writer.write(output, min(hop.toLong(), duration - pos).toInt())
            }
        }
    }
    return copy(
        source = target, offset = 0, length = duration, sourceLength = duration, midi = null,
        fadeIn = (fadeIn / speed.toDouble()).roundToLong(), fadeOut = (fadeOut / speed.toDouble()).roundToLong(),
        inSkip = (inSkip / speed.toDouble()).roundToLong(), outSkip = (outSkip / speed.toDouble()).roundToLong(),
    )
}

/** Bake only the pre-fader insert chain. Routing, sidechain and automation stay editable. */
fun Track.freeze(dir: File, tail: Long = 0): Track {
    require(!bus && !frozen && clips.isNotEmpty() && tail >= 0)
    val isolated = copy(
        volume = 0f, pan = 0f, mute = false, automation = emptyList(), panCurve = emptyList(),
        outputId = null, sendId = null, sidechainId = null, duck = 0f,
    )
    val p = Project(tracks = listOf(isolated), master = Track())
    val start = clips.minOf { it.start }
    val range = BounceRange(RATE, start, p.end, tail)
    val target = uid()
    sourceFile(dir, target).atomicWrite { stream ->
        val writer = PcmWriter(stream)
        range.render(dir, p, { true }, writer::write)
    }
    val audio = Clip(source = target, start = start, length = range.frames, name = name)
    return copy(clips = listOf(audio), trim = 0f, fx = Fx(), wetCurve=emptyList(), thaw = FrozenSource(clips, trim, fx, wetCurve))
}

/** Insert a gap at the cursor. Split children keep their fades and original media. */
fun Clip.insertSilence(frame: Long, duration: Long): List<Clip> {
    if (duration <= 0 || frame < start || frame >= end) return listOf(this)
    return split(frame).map { if (it.start >= frame) it.copy(start = Math.addExact(it.start, duration)) else it }
}

/** Consolidate selected clips and gaps before mixer FX, writing a fresh immutable source. */
fun mergeClips(dir: File, clips: List<Clip>): Clip {
    require(clips.isNotEmpty())
    val track = Track(name = clips.minBy { it.start }.name, clips = clips)
    return track.freeze(dir).clips.single()
}
