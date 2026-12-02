package com.taalika.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Primitive strokes on the dayan (right drum) and bayan (left drum). */
enum class Stroke(val bayan: Boolean, val closed: Boolean) {
    NA(false, false), TIN(false, false), TUN(false, false),
    TE(false, true), RA(false, true),
    GE(true, false), KE(true, true);
}

/**
 * Modal tabla synthesis.
 *
 * Dayan: the syahi makes the membrane's modes fall into near-harmonic *clusters*
 * (Raman): the 2nd harmonic is a pair of modes, the 3rd a pair plus one, and so on.
 * Members of a cluster are a fraction of a percent apart, which makes the slow beating
 * and shimmer of a real dayan. Which clusters ring, and for how long, depends on where
 * the stroke lands and which fingers stay on the skin.
 *
 * Bayan: a looser, less harmonic membrane whose pitch the palm bends.
 *
 * Every stroke is: a contact pulse (its length sets brightness) exciting the modes,
 * a quick downward pitch settle after the hit (tension nonlinearity), and a short
 * band of skin/finger noise.
 */
class TablaSynth(private val sr: Int) {
    private val tableSize = 8192
    private val table = FloatArray(tableSize + 1) { sin(2 * PI * it / tableSize).toFloat() }

    private class Mode(val f: Double, val amp: Double, val tau: Double)

    private class Spec(
        val contactMs: Double,      // finger/palm contact time; shorter = brighter
        val glide: Double,          // initial pitch excess after the hit
        val glideTau: Double,
        val palmBend: Double,       // slow upward bend by palm pressure (bayan)
        val noiseHz: Double, val noiseQ: Double, val noiseTau: Double, val noiseGain: Double,
        val fastShare: Double = 0.6,  // fraction of each mode's energy in the quick initial decay
    )

    /**
     * @param velocity 0..1 – harder strokes are brighter (shorter contact) and bend more.
     */
    fun render(stroke: Stroke, dayanHz: Double, bayanHz: Double, velocity: Double, rnd: Random): DoubleArray {
        val v = velocity.coerceIn(0.2, 1.0)
        val modes: List<Mode>
        val spec: Spec
        when (stroke) {
            // Na/Ta: index finger flicks the kinar, ring finger rests on the maidan and
            // kills the fundamental. Bright, long ringing upper harmonics.
            Stroke.NA -> {
                modes = dayan(dayanHz, rnd,
                    w = doubleArrayOf(0.18, 1.0, 0.85, 0.6, 0.42, 0.3, 0.2, 0.14, 0.09, 0.06),
                    tau1 = 0.62, tauExp = 0.5, damp = doubleArrayOf(0.15, 1.0, 1.0, 1.0, 0.9))
                spec = Spec(0.55, 0.006 * v, 0.03, 0.0, 3800.0, 1.2, 0.0025, 0.18, fastShare = 0.6)
            }
            // Tin: struck on the maidan beside the syahi, ring finger touching lightly.
            Stroke.TIN -> {
                modes = dayan(dayanHz, rnd,
                    w = doubleArrayOf(0.55, 1.0, 0.62, 0.36, 0.22, 0.14, 0.09, 0.06, 0.04, 0.03),
                    tau1 = 0.58, tauExp = 0.55, damp = doubleArrayOf(0.5, 1.0, 1.0, 0.95, 0.9))
                spec = Spec(0.9, 0.008 * v, 0.035, 0.0, 2600.0, 1.0, 0.003, 0.1, fastShare = 0.55)
            }
            // Tu/Tun: index finger strikes the syahi centre and lifts off – free ringing,
            // dominated by the fundamental.
            Stroke.TUN -> {
                modes = dayan(dayanHz, rnd,
                    w = doubleArrayOf(1.0, 0.32, 0.14, 0.08, 0.05, 0.03, 0.02, 0.015, 0.01, 0.008),
                    tau1 = 0.8, tauExp = 0.75, damp = doubleArrayOf(1.0, 1.0, 1.0, 1.0, 1.0))
                spec = Spec(1.6, 0.012 * v, 0.04, 0.0, 1200.0, 0.9, 0.004, 0.06, fastShare = 0.35)
            }
            // Te/Ti: middle and ring fingers strike the syahi and stay down – dry, dead.
            Stroke.TE -> {
                modes = dayan(dayanHz, rnd,
                    w = doubleArrayOf(0.8, 0.65, 0.5, 0.36, 0.26, 0.18, 0.12, 0.08, 0.05, 0.04),
                    tau1 = 0.05, tauExp = 0.35, damp = doubleArrayOf(1.0, 1.0, 1.0, 1.0, 1.0))
                spec = Spec(2.4, 0.01 * v, 0.01, 0.0, 1600.0, 0.8, 0.007, 0.45)
            }
            // Ra/Re: index finger on the syahi, stays down; lighter than Te.
            Stroke.RA -> {
                modes = dayan(dayanHz, rnd,
                    w = doubleArrayOf(0.7, 0.6, 0.45, 0.3, 0.2, 0.14, 0.1, 0.06, 0.04, 0.03),
                    tau1 = 0.04, tauExp = 0.35, damp = doubleArrayOf(1.0, 1.0, 1.0, 1.0, 1.0))
                spec = Spec(2.0, 0.008 * v, 0.01, 0.0, 1900.0, 0.8, 0.006, 0.4)
            }
            // Ge/Ghe: fingers strike the bayan near the syahi, heel of the palm resting
            // and pressing – a resonant boom whose pitch bends.
            Stroke.GE -> {
                modes = bayan(bayanHz, rnd, tauScale = 1.0)
                spec = Spec(3.5, 0.035 * v, 0.045, 0.02 + rnd.nextDouble() * 0.05, 700.0, 0.7, 0.006, 0.12, fastShare = 0.4)
            }
            // Ke/Ka/Kat: flat palm slaps the bayan and stays – a thud.
            Stroke.KE -> {
                modes = bayan(bayanHz * 1.08, rnd, tauScale = 0.07)
                spec = Spec(5.0, 0.02 * v, 0.02, 0.0, 1400.0, 0.7, 0.012, 0.7)
            }
        }
        val contact = spec.contactMs / 1000.0 * (1.3 - 0.5 * v)
        val longest = modes.maxOf { it.tau }
        val n = (sr * minOf(1.8, maxOf(0.12, longest * 6.0))).toInt()
        val out = DoubleArray(n)
        for (m in modes) addMode(out, m, contact, spec, v)
        addNoise(out, rnd, spec, v)
        // Soft onset over the contact time, short fade at the end.
        val rise = (contact * sr).toInt().coerceAtLeast(1)
        for (i in 0 until minOf(rise, n)) out[i] *= 0.5 - 0.5 * cos(PI * i / rise)
        val fade = (0.004 * sr).toInt().coerceAtMost(n)
        for (i in 0 until fade) out[n - 1 - i] *= i.toDouble() / fade
        return out
    }

    // ------------------------------------------------------------------ mode sets

    /** Members per harmonic cluster: (0,1) | (1,1)x2 | (2,1)x2,(0,2) | (3,1)x2,(1,2)x2 | ... */
    private val clusterSize = intArrayOf(1, 2, 3, 4, 5, 5, 5, 5, 5, 5)

    private fun dayan(f0: Double, rnd: Random, w: DoubleArray, tau1: Double, tauExp: Double, damp: DoubleArray): List<Mode> {
        val modes = ArrayList<Mode>()
        for (k in 1..w.size) {
            val c = clusterSize[k - 1]
            val centre = f0 * k * (1 + 0.0018 * (k - 1))         // upper partials slightly sharp
            val d = if (k - 1 < damp.size) damp[k - 1] else damp.last()
            for (j in 0 until c) {
                val spread = 0.0012 + 0.0005 * k
                val f = centre * (1 + spread * gauss(rnd))
                val share = if (j == 0) 1.0 else 0.25 + 0.3 * rnd.nextDouble()
                val a = w[k - 1] * share * (0.8 + 0.2 * rnd.nextDouble())
                val tau = tau1 * d * k.toDouble().pow(-tauExp) * (0.8 + 0.4 * rnd.nextDouble())
                modes += Mode(f, a, tau)
            }
        }
        // Weak, fast-dying inharmonic skin modes outside the syahi's influence.
        repeat(10) {
            val f = f0 * (4.5 + rnd.nextDouble() * 12)
            modes += Mode(f, 0.06 * w[1] * rnd.nextDouble(), 0.012 + rnd.nextDouble() * 0.03)
        }
        return modes
    }

    private val bayanRatios = doubleArrayOf(1.0, 1.53, 2.0, 2.44, 2.97, 3.48, 4.02, 4.6)
    private val bayanAmps = doubleArrayOf(1.0, 0.16, 0.42, 0.1, 0.18, 0.06, 0.07, 0.03)
    private val bayanTaus = doubleArrayOf(0.5, 0.12, 0.24, 0.08, 0.11, 0.05, 0.06, 0.035)

    private fun bayan(f0: Double, rnd: Random, tauScale: Double): List<Mode> {
        val modes = ArrayList<Mode>()
        for (i in bayanRatios.indices) {
            // Off-centre syahi splits each mode into a close pair.
            repeat(if (i == 0) 1 else 2) {
                val f = f0 * bayanRatios[i] * (1 + 0.004 * gauss(rnd))
                val a = bayanAmps[i] * (if (it == 0) 1.0 else 0.35) * (0.7 + 0.3 * rnd.nextDouble())
                modes += Mode(f, a, bayanTaus[i] * tauScale * (0.85 + 0.3 * rnd.nextDouble()))
            }
        }
        return modes
    }

    // ------------------------------------------------------------------ rendering

    /** Magnitude spectrum of a half-cosine force pulse of length [t] – the stroke's "touch". */
    private fun excitation(f: Double, t: Double): Double {
        val x = f * t
        val den = 1 - 4 * x * x
        val e = if (abs(den) < 1e-6) PI / 4 else abs(cos(PI * x) / den)
        return maxOf(e, 0.015 / (1 + x))
    }

    private fun addMode(out: DoubleArray, m: Mode, contact: Double, s: Spec, v: Double) {
        if (m.f >= sr * 0.45) return
        val amp = m.amp * excitation(m.f, contact)
        if (amp < 1e-5) return
        // Two-stage decay: a quick initial drop (energy radiated / taken by the hand)
        // followed by the slower ring that gives the pitch.
        val decay = exp(-1.0 / (m.tau * sr))
        val fastDecay = exp(-1.0 / (minOf(m.tau, 0.05 + m.tau * 0.12) * sr))
        var fast = amp * s.fastShare
        val gDecay = exp(-1.0 / (s.glideTau * sr))
        val bendRate = 1.0 / (0.18 * sr)
        var env = amp * (1 - s.fastShare)
        var g = s.glide
        var bend = 0.0
        var ph = 0.0
        val base = m.f / sr * tableSize
        for (i in out.indices) {
            val idx = ph.toInt()
            val frac = ph - idx
            out[i] += (env + fast) * (table[idx] + (table[idx + 1] - table[idx]) * frac)
            ph += base * (1 + g + bend)
            if (ph >= tableSize) ph -= tableSize
            g *= gDecay
            if (s.palmBend > 0) bend += (s.palmBend * v - bend) * bendRate
            env *= decay
            fast *= fastDecay
            if (env + fast < 2e-6) break
        }
    }

    /** Band-passed noise burst for the finger/palm contact (RBJ band-pass). */
    private fun addNoise(out: DoubleArray, rnd: Random, s: Spec, v: Double) {
        val w0 = 2 * PI * s.noiseHz / sr
        val alpha = sin(w0) / (2 * s.noiseQ)
        val a0 = 1 + alpha
        val b0 = alpha / a0
        val b2 = -alpha / a0
        val a1 = -2 * cos(w0) / a0
        val a2 = (1 - alpha) / a0
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        val decay = exp(-1.0 / (s.noiseTau * sr))
        var env = s.noiseGain * (0.6 + 0.4 * v)
        val n = minOf(out.size, (s.noiseTau * 8 * sr).toInt())
        for (i in 0 until n) {
            val x = rnd.nextDouble(-1.0, 1.0)
            val y = b0 * x + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            out[i] += env * y
            env *= decay
        }
    }

    private fun gauss(rnd: Random): Double {
        // Approximate standard normal, clipped.
        var s = 0.0
        repeat(4) { s += rnd.nextDouble() }
        return ((s - 2.0) * 1.73).coerceIn(-2.5, 2.5)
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

/**
 * Pre-rendered strokes for one tuning: [LAYERS] dynamic layers × [TAKES] takes each, so
 * repeated bols never sound machine-identical.
 */
class TablaBank(private val takes: Map<Stroke, Array<Array<FloatArray>>>) {
    private val last = HashMap<Stroke, Int>()

    /** Picks a take for [velocity], never the same take twice in a row. Audio thread only. */
    fun pick(stroke: Stroke, velocity: Float, rnd: Random): FloatArray {
        val layer = if (velocity >= 0.85f) 1 else 0
        val options = takes.getValue(stroke)[layer]
        var i = rnd.nextInt(options.size)
        if (i == last[stroke]) i = (i + 1) % options.size
        last[stroke] = i
        return options[i]
    }

    companion object {
        const val LAYERS = 2
        const val TAKES = 4
        private val layerVelocity = doubleArrayOf(0.62, 1.0)
        private val peak = mapOf(
            Stroke.NA to 0.5, Stroke.TIN to 0.46, Stroke.TUN to 0.5, Stroke.TE to 0.38,
            Stroke.RA to 0.28, Stroke.GE to 0.6, Stroke.KE to 0.4,
        )

        fun build(sr: Int, dayanHz: Double, seed: Int = 7): TablaBank {
            val synth = TablaSynth(sr)
            val rnd = Random(seed)
            // Bayan sits around Pa two octaves below the dayan's Sa (~100 Hz for a C# tabla).
            val bayanHz = dayanHz * 0.375
            val result = HashMap<Stroke, Array<Array<FloatArray>>>()
            for (s in Stroke.values()) {
                val raw = Array(LAYERS) { l ->
                    Array(TAKES) { synth.render(s, dayanHz, bayanHz, layerVelocity[l], rnd) }
                }
                // One gain per stroke (from the loud layer) keeps soft takes softer.
                val ref = raw[LAYERS - 1].maxOf { take -> take.maxOf { abs(it) } }.takeIf { it > 0 } ?: 1.0
                val g = peak.getValue(s) / ref
                result[s] = Array(LAYERS) { l ->
                    Array(TAKES) { t -> FloatArray(raw[l][t].size) { (raw[l][t][it] * g * (0.75 + 0.25 * l)).toFloat() } }
                }
            }
            return TablaBank(result)
        }
    }
}
