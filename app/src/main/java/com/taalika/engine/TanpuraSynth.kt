package com.taalika.engine

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Tuning of the first tanpura string (the other three are Sa, Sa, and low Sa). */
enum class TanpuraTuning(val label: String, val ratio: Double) {
    PA("Pa", 3.0 / 4.0),          // Pa of the lower octave
    MA("Ma", 2.0 / 3.0),          // shuddha Ma, lower octave
    NI("Ni", 15.0 / 16.0),        // shuddha Ni, lower octave
    KOMAL_NI("Komal Ni", 8.0 / 9.0),
    SA("Sa", 1.0);

    override fun toString() = label
}

/**
 * Tanpura synthesis by additive harmonics.
 *
 * The bridge (jawari) makes energy move up and down the harmonic series as the string
 * rings, which is what gives the tanpura its shimmering buzz. Here that is a bright band
 * of harmonics whose centre sweeps upward after the pluck and slowly undulates.
 */
class TanpuraSynth(private val sr: Int) {
    private val tableSize = 4096
    private val table = FloatArray(tableSize + 1) { sin(2 * PI * it / tableSize).toFloat() }

    fun pluck(f: Double, seconds: Double, rnd: Random, brightness: Double = 1.0): FloatArray {
        val n = (seconds * sr).toInt()
        val out = FloatArray(n)
        val maxH = minOf(48, (9000.0 / f).toInt())
        val block = 64
        val sweepRate = 0.28 + rnd.nextDouble() * 0.1
        val sweepPhase = rnd.nextDouble() * 2 * PI
        for (k in 1..maxH) {
            val inc = f * k / sr * tableSize
            var ph = rnd.nextDouble() * tableSize
            val base = 1.0 / k.toDouble().pow(0.75)
            var i = 0
            var wPrev = weight(k, 0.0, base, brightness, sweepRate, sweepPhase)
            while (i < n) {
                val t1 = (i + block).toDouble() / sr
                val wNext = weight(k, t1, base, brightness, sweepRate, sweepPhase)
                val end = minOf(n, i + block)
                val step = (wNext - wPrev) / block
                var w = wPrev
                for (j in i until end) {
                    val idx = ph.toInt()
                    val frac = (ph - idx).toFloat()
                    val s = table[idx] + (table[idx + 1] - table[idx]) * frac
                    out[j] += (s * w).toFloat()
                    w += step
                    ph += inc
                    if (ph >= tableSize) ph -= tableSize
                }
                wPrev = wNext
                i = end
            }
        }
        // Pluck attack and overall decay.
        var peak = 1e-9f
        for (j in 0 until n) {
            val t = j.toDouble() / sr
            val env = (1 - exp(-t / 0.006)) * exp(-t / 3.2) * fadeOut(j, n)
            out[j] = (out[j] * env).toFloat()
            if (kotlin.math.abs(out[j]) > peak) peak = kotlin.math.abs(out[j])
        }
        val g = 0.42f / peak
        for (j in 0 until n) out[j] *= g
        return out
    }

    private fun fadeOut(j: Int, n: Int): Double {
        val fadeLen = sr / 2
        val left = n - j
        return if (left < fadeLen) left.toDouble() / fadeLen else 1.0
    }

    private fun weight(k: Int, t: Double, base: Double, brightness: Double, rate: Double, phase: Double): Double {
        // Centre of the bright band (in harmonic numbers): rises after the pluck, then breathes.
        val centre = 3 + 11 * (1 - exp(-t / 0.9)) + 3 * sin(2 * PI * rate * t + phase)
        val sigma = 3.5
        val band = exp(-((k - centre) * (k - centre)) / (2 * sigma * sigma))
        val highDecay = exp(-t * k * 0.018)
        return base * (0.35 + 1.4 * brightness * band) * highDecay / sqrt(1.0 + k * 0.05)
    }
}

/** Four pre-rendered tanpura strings for one tuning. */
class TanpuraBank(val strings: List<FloatArray>) {
    companion object {
        fun build(sr: Int, saHz: Double, tuning: TanpuraTuning, seed: Int = 11): TanpuraBank {
            val synth = TanpuraSynth(sr)
            val rnd = Random(seed)
            val cents = { c: Double -> 2.0.pow(c / 1200) }
            val len = 6.5
            return TanpuraBank(listOf(
                synth.pluck(saHz * tuning.ratio, len, rnd),
                synth.pluck(saHz * cents(1.5), len, rnd),        // two middle Sa strings,
                synth.pluck(saHz * cents(-1.5), len, rnd),       // slightly apart for natural beating
                synth.pluck(saHz / 2, len, rnd, brightness = 1.2), // kharaj (low) Sa
            ))
        }
    }
}
