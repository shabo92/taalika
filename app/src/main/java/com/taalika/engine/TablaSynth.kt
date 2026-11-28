package com.taalika.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Primitive strokes on the dayan (right drum) and bayan (left drum). */
enum class Stroke { NA, TIN, TUN, TE, RA, GE, KE }

/**
 * Physically-inspired tabla synthesis.
 *
 * The dayan's syahi makes its modes nearly harmonic (C.V. Raman's observation), so each
 * dayan stroke is a sum of decaying harmonics of the tuned Sa, plus a short noise burst
 * for the hand contact. The bayan is a low, gliding membrane tone.
 */
class TablaSynth(private val sr: Int) {

    fun render(stroke: Stroke, dayanHz: Double, bayanHz: Double, rnd: Random): FloatArray {
        return when (stroke) {
            // Na / Ta: sharp strike on the kinar (rim) – bright, ringing overtones.
            Stroke.NA -> build(0.9, peak = 0.55) { o ->
                modes(o, dayanHz,
                    ratios = doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.02, 7.1),
                    amps = doubleArrayOf(0.45, 1.0, 0.7, 0.4, 0.25, 0.12, 0.08),
                    taus = doubleArrayOf(0.45, 0.42, 0.32, 0.22, 0.14, 0.08, 0.05))
                noise(o, rnd, tau = 0.004, gain = 0.5, lp = 0.55, hp = true)
            }
            // Tin / Dhin's right hand: open stroke on the sur, strong fundamental, long ring.
            Stroke.TIN -> build(1.1, peak = 0.5) { o ->
                modes(o, dayanHz,
                    ratios = doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0),
                    amps = doubleArrayOf(1.0, 0.55, 0.3, 0.15, 0.08),
                    taus = doubleArrayOf(0.6, 0.42, 0.28, 0.18, 0.12))
                noise(o, rnd, tau = 0.005, gain = 0.25, lp = 0.35, hp = true)
            }
            // Tu / Tun: struck in the centre with the finger lifted – almost pure fundamental.
            Stroke.TUN -> build(1.3, peak = 0.5) { o ->
                modes(o, dayanHz,
                    ratios = doubleArrayOf(1.0, 2.0, 3.0),
                    amps = doubleArrayOf(1.0, 0.22, 0.08),
                    taus = doubleArrayOf(0.85, 0.35, 0.18))
                noise(o, rnd, tau = 0.006, gain = 0.15, lp = 0.15, hp = false)
            }
            // Te / Ti: closed centre stroke – dry and damped.
            Stroke.TE -> build(0.18, peak = 0.42) { o ->
                modes(o, dayanHz,
                    ratios = doubleArrayOf(1.0, 2.0, 3.0, 4.0),
                    amps = doubleArrayOf(0.6, 0.5, 0.35, 0.2),
                    taus = doubleArrayOf(0.035, 0.03, 0.022, 0.015))
                noise(o, rnd, tau = 0.012, gain = 0.8, lp = 0.3, hp = false)
            }
            // Ra: lighter closed stroke used inside TiRaKiTa.
            Stroke.RA -> build(0.15, peak = 0.3) { o ->
                modes(o, dayanHz,
                    ratios = doubleArrayOf(1.0, 2.0, 3.0),
                    amps = doubleArrayOf(0.5, 0.4, 0.25),
                    taus = doubleArrayOf(0.03, 0.025, 0.018))
                noise(o, rnd, tau = 0.01, gain = 0.8, lp = 0.25, hp = false)
            }
            // Ge / Ghe: resonant bayan stroke with the characteristic pitch glide.
            Stroke.GE -> build(1.2, peak = 0.62) { o ->
                glideTone(o, bayanHz, glide = 0.07, glideTau = 0.09,
                    ratios = doubleArrayOf(1.0, 2.0, 3.0, 4.1),
                    amps = doubleArrayOf(1.0, 0.35, 0.12, 0.05),
                    taus = doubleArrayOf(0.5, 0.28, 0.15, 0.08))
                noise(o, rnd, tau = 0.008, gain = 0.18, lp = 0.08, hp = false)
            }
            // Ke / Ka / Kat: flat-palm slap on the bayan – a dull thud.
            Stroke.KE -> build(0.16, peak = 0.4) { o ->
                glideTone(o, bayanHz * 1.15, glide = 0.0, glideTau = 1.0,
                    ratios = doubleArrayOf(1.0, 2.3),
                    amps = doubleArrayOf(1.0, 0.4),
                    taus = doubleArrayOf(0.035, 0.02))
                noise(o, rnd, tau = 0.015, gain = 0.9, lp = 0.12, hp = false)
            }
        }
    }

    private inline fun build(seconds: Double, peak: Double, body: (DoubleArray) -> Unit): FloatArray {
        val o = DoubleArray((seconds * sr).toInt())
        body(o)
        // 3 ms fade-out at the very end to avoid clicks.
        val fade = (0.003 * sr).toInt().coerceAtMost(o.size)
        for (i in 0 until fade) o[o.size - 1 - i] *= i.toDouble() / fade
        val max = o.maxOf { abs(it) }.takeIf { it > 0 } ?: 1.0
        val g = peak / max
        return FloatArray(o.size) { (o[it] * g).toFloat() }
    }

    private fun modes(o: DoubleArray, f0: Double, ratios: DoubleArray, amps: DoubleArray, taus: DoubleArray) {
        for (m in ratios.indices) {
            val f = f0 * ratios[m]
            if (f >= sr * 0.45) continue
            val w = 2 * PI * f / sr
            val decay = exp(-1.0 / (taus[m] * sr))
            var env = amps[m]
            for (i in o.indices) {
                o[i] += env * sin(w * i)
                env *= decay
                if (env < 1e-5) break
            }
        }
    }

    /** Tone whose pitch starts [glide] above [f0] and settles with time constant [glideTau]. */
    private fun glideTone(
        o: DoubleArray, f0: Double, glide: Double, glideTau: Double,
        ratios: DoubleArray, amps: DoubleArray, taus: DoubleArray,
    ) {
        for (m in ratios.indices) {
            var phase = 0.0
            val decay = exp(-1.0 / (taus[m] * sr))
            val glideDecay = exp(-1.0 / (glideTau * sr))
            var g = glide
            var env = amps[m]
            for (i in o.indices) {
                val f = f0 * ratios[m] * (1 + g)
                phase += 2 * PI * f / sr
                o[i] += env * sin(phase)
                env *= decay
                g *= glideDecay
                if (env < 1e-5) break
            }
        }
    }

    /** Exponentially decaying noise burst through a one-pole low-pass (optionally high-passed). */
    private fun noise(o: DoubleArray, rnd: Random, tau: Double, gain: Double, lp: Double, hp: Boolean) {
        val decay = exp(-1.0 / (tau * sr))
        var env = gain
        var y = 0.0
        var prev = 0.0
        val n = (tau * 8 * sr).toInt().coerceAtMost(o.size)
        for (i in 0 until n) {
            val x = rnd.nextDouble(-1.0, 1.0)
            y += lp * (x - y)
            val v = if (hp) y - prev else y
            prev = y
            o[i] += env * v * (if (hp) 2.0 else 1.0)
            env *= decay
        }
    }
}

/** Maps spoken bols to the strokes they are played with. */
object Bols {
    private val map: Map<String, List<Stroke>> = mapOf(
        "Dha" to listOf(Stroke.NA, Stroke.GE),
        "Dhin" to listOf(Stroke.TIN, Stroke.GE),
        "Dhi" to listOf(Stroke.TIN, Stroke.GE),
        "Din" to listOf(Stroke.TUN, Stroke.GE),
        "Di" to listOf(Stroke.TIN),
        "Ta" to listOf(Stroke.NA),
        "Na" to listOf(Stroke.NA),
        "Tin" to listOf(Stroke.TIN),
        "Tu" to listOf(Stroke.TUN),
        "Tun" to listOf(Stroke.TUN),
        "Ti" to listOf(Stroke.TE),
        "Te" to listOf(Stroke.TE),
        "Ra" to listOf(Stroke.RA),
        "Ki" to listOf(Stroke.KE),
        "Ka" to listOf(Stroke.KE),
        "Ke" to listOf(Stroke.KE),
        "Kat" to listOf(Stroke.KE),
        "Ge" to listOf(Stroke.GE),
        "Ga" to listOf(Stroke.GE),
        "Ghe" to listOf(Stroke.GE),
    )

    val names: Set<String> get() = map.keys

    fun strokes(bol: String): List<Stroke>? = map[bol]

    fun isRest(bol: String) = bol == "-"
}

/** Pre-rendered bols for one tuning. */
class TablaBank(val samples: Map<String, FloatArray>) {
    companion object {
        fun build(sr: Int, dayanHz: Double, seed: Int = 7): TablaBank {
            val synth = TablaSynth(sr)
            val rnd = Random(seed)
            // Bayan sits around Pa two octaves below the dayan's Sa (~100 Hz for a C# tabla).
            val bayanHz = dayanHz * 0.375
            val strokes = Stroke.values().associateWith { synth.render(it, dayanHz, bayanHz, rnd) }
            val out = HashMap<String, FloatArray>()
            for (bol in Bols.names) {
                val parts = Bols.strokes(bol)!!.map { strokes.getValue(it) }
                val len = parts.maxOf { it.size }
                out[bol] = FloatArray(len) { i -> parts.sumOf { p -> if (i < p.size) p[i].toDouble() else 0.0 }.toFloat() }
            }
            return TablaBank(out)
        }
    }
}
