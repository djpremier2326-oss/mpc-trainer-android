package studio.smoky

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class MeterTest {
    @Test fun integratedLevelsAndSilence() {
        val samples = FloatArray(2 * RATE) { i -> sin(2 * PI * 1000 * (i / 2) / RATE).toFloat() }
        val analyzer = Loudness()
        analyzer.feed(samples, RATE)
        val r = analyzer.finish()
        assertEquals(0.0, r.peak, 0.001)
        assertEquals(-3.0103, r.rms, 0.001)
        assertEquals(1.0, r.correlation, 1e-6)
        assertEquals(0.0, requireNotNull(r.integrated), 0.1)
        assertTrue(requireNotNull(r.interpolatedPeak) >= r.peak)
        val blank = Loudness()
        blank.feed(FloatArray(2 * RATE), RATE)
        val silence = blank.finish()
        assertNull(silence.integrated)
        assertEquals(Double.NEGATIVE_INFINITY, silence.peak, 0.0)
    }

    @Test fun spectrumAndInterSamplePeakIncludeOppositePolarity() {
        val samples = FloatArray(2048) { i ->
            val x = sin(PI/4 + PI/2 * (i/2)).toFloat()
            if (i % 2 == 0) x else -x
        }
        val (r, bars) = Spectrum().measure(samples)
        assertEquals(-1.0, r.correlation, 1e-6)
        assertEquals(1f, bars.maxOrNull()!!, 0.001f)
        val analyzer = Loudness()
        analyzer.feed(samples, samples.size/2)
        val result = analyzer.finish()
        assertTrue(requireNotNull(result.interpolatedPeak) - result.peak > 2.5)
        assertNull(result.integrated)
    }

    @Test fun matchingNeverBoostsTheQuieterTrack() {
        val mix = Readings(-0.2, -16.0, 0.4, -15.0, 0.2)
        val reference = Readings(-1.0, -9.0, 0.8, -8.0, -0.5)
        val m = requireNotNull(matchLevels(mix, reference))
        assertEquals(-16.2, m.target, 1e-6)
        assertTrue(m.gainA in 0f..1f && m.gainB in 0f..1f)
        assertEquals(-15.0 + dbfs(m.gainA.toDouble()), -8.0 + dbfs(m.gainB.toDouble()), 1e-5)
        assertNull(matchLevels(mix, reference.copy(integrated=null)))
    }
}
