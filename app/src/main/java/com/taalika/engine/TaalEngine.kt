package com.taalika.engine

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.exp
import kotlin.math.pow
import kotlin.random.Random

/**
 * Sample-accurate tabla + tanpura engine. Pure Kotlin (no Android APIs) so it can be
 * tested on a desktop JVM. Call [render] from a single audio thread; every setter is
 * safe to call from the UI thread.
 */
class TaalEngine(val sampleRate: Int) {

    companion object {
        val KEY_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        const val MIN_BPM = 10
        const val MAX_BPM = 720

        /** Dayan Sa for a key: kept between G3 and F#4, the range of real tablas. */
        fun tablaSaHz(key: Int, cents: Double): Double {
            val midi = 60 + key - (if (key >= 7) 12 else 0)
            return 440.0 * 2.0.pow((midi - 69) / 12.0) * 2.0.pow(cents / 1200.0)
        }

        fun layaName(bpm: Double): String = when {
            bpm < 30 -> "Ati-vilambit"
            bpm < 80 -> "Vilambit"
            bpm < 160 -> "Madhya"
            bpm < 320 -> "Drut"
            else -> "Ati-drut"
        }
    }

    // ---- Parameters (UI thread writes, audio thread reads) ----
    @Volatile var bpm: Double = 120.0
        set(v) { field = v.coerceIn(MIN_BPM.toDouble(), MAX_BPM.toDouble()) }
    @Volatile var tablaVolume = 0.9f
    @Volatile var tanpuraVolume = 0.85f
    /** Seconds for one full round of four plucks. */
    @Volatile var tanpuraCycleSec = 4.8
        set(v) { field = v.coerceIn(2.0, 10.0) }

    @Volatile var taal: Taal = Taals.all[0]
        private set

    // ---- State for the UI ----
    @Volatile var currentMatra = -1
        private set
    @Volatile var cycleCount = 0
        private set
    @Volatile var tablaPlaying = false
        private set
    @Volatile var tanpuraPlaying = false
        private set
    val isReady: Boolean get() = tablaBank != null && tanpuraBank != null

    /** Total stereo frames rendered so far (audio thread writes). */
    @Volatile var framesRendered = 0L
        private set

    // Log of matra onsets by frame, so the UI can show the beat that is *audible* now
    // rather than the one just computed (which is ahead by the output latency).
    private val logSize = 256
    private val logFrame = LongArray(logSize)
    private val logBeat = IntArray(logSize)     // matra, or -1 when the tabla stopped
    private val logCycle = IntArray(logSize)
    @Volatile private var logCount = 0L

    /**
     * Matra (and avartan) that was sounding at output frame [frame], as
     * `matra to cycle`; matra is -1 if the tabla was silent then.
     */
    fun beatAt(frame: Long): Pair<Int, Int> {
        val n = logCount
        var k = n - 1
        while (k >= 0 && k > n - logSize) {
            val slot = (k % logSize).toInt()
            if (logFrame[slot] <= frame) return logBeat[slot] to logCycle[slot]
            k--
        }
        return -1 to 0
    }

    private fun logBeat(beat: Int) {
        val slot = (logCount % logSize).toInt()
        logFrame[slot] = frameNow
        logBeat[slot] = beat
        logCycle[slot] = cycleCount
        logCount = logCount + 1
    }
    private var frameNow = 0L

    // ---- Sound banks (rebuilt off the audio thread) ----
    @Volatile private var tablaBank: TablaBank? = null
    @Volatile private var tanpuraBank: TanpuraBank? = null
    private val builder = Executors.newSingleThreadExecutor { r -> Thread(r, "taal-synth").apply { isDaemon = true } }
    private val tablaGen = AtomicInteger()
    private val tanpuraGen = AtomicInteger()
    private var key = 1
    private var cents = 0.0
    private var tuning = TanpuraTuning.PA

    private val commands = ConcurrentLinkedQueue<() -> Unit>()

    // ---- Voices ----
    private class Voice(
        val data: FloatArray,
        val gain: Float,
        val drum: Int,          // DAYAN, BAYAN or TANPURA
        val panL: Float,
        val panR: Float,
        var delay: Int,         // samples to wait before sounding
    ) {
        var pos = 0
        var level = 1f
        var fade = 1f           // per-sample multiplier once damped (1 = not damped)
    }
    private val DAYAN = 0
    private val BAYAN = 1
    private val TANPURA = 2
    private val voices = ArrayList<Voice>(64)
    private val maxVoices = 64

    // ---- Sequencer state (audio thread only) ----
    private var matra = 0
    private var nextSub = 0
    private var progress = 0.0
    private var tanpuraPos = 0.0
    private var nextString = 0
    private val pluckAt = doubleArrayOf(0.0, 0.26, 0.46, 0.66)
    private val stringGain = floatArrayOf(0.85f, 0.75f, 0.75f, 1.0f)
    private val stringPan = floatArrayOf(-0.15f, 0.05f, -0.05f, 0.15f)
    private val rnd = Random(3)
    private val reverb = Reverb(sampleRate)

    // ------------------------------------------------------------------ public API

    fun setPitch(key: Int, cents: Double) {
        this.key = key; this.cents = cents
        rebuildTabla(); rebuildTanpura()
    }

    fun setTanpuraTuning(t: TanpuraTuning) {
        tuning = t
        rebuildTanpura()
    }

    fun selectTaal(t: Taal) {
        commands += {
            taal = t
            if (tablaPlaying) restartTabla()
        }
    }

    fun startTabla() = commands.add { restartTabla(); tablaPlaying = true }
    fun stopTabla() = commands.add {
        if (tablaPlaying) logBeat(-1)
        tablaPlaying = false; currentMatra = -1; damp(DAYAN, 0.12); damp(BAYAN, 0.12)
    }
    fun startTanpura() = commands.add { tanpuraPos = 0.0; nextString = 0; tanpuraPlaying = true }
    fun stopTanpura() = commands.add { tanpuraPlaying = false; damp(TANPURA, 0.25) }

    /** Blocks until banks for the current settings exist (used by tests and first start). */
    fun awaitReady() { builder.submit {}.get() }

    /**
     * Renders [frames] stereo frames into [out] as interleaved L/R floats
     * (out must hold at least 2 × frames values).
     */
    fun render(out: FloatArray, frames: Int) {
        frameNow = framesRendered
        while (true) (commands.poll() ?: break).invoke()
        val tb = tablaBank
        val pb = tanpuraBank
        val advance = bpm / (60.0 * sampleRate)
        val cycleLen = tanpuraCycleSec * sampleRate
        val tv = tablaVolume
        val pv = tanpuraVolume
        val start = framesRendered
        for (i in 0 until frames) {
            frameNow = start + i
            if (tablaPlaying && tb != null) tickTabla(tb, advance)
            if (tanpuraPlaying && pb != null) tickTanpura(pb, cycleLen)
            var l = 0f
            var r = 0f
            var send = 0f
            var v = 0
            while (v < voices.size) {
                val voice = voices[v]
                if (voice.delay > 0) { voice.delay--; v++; continue }
                val vol = if (voice.drum == TANPURA) pv else tv
                val s = voice.data[voice.pos] * voice.gain * voice.level * vol
                l += s * voice.panL
                r += s * voice.panR
                send += if (voice.drum == TANPURA) s * 0.12f else s * 0.22f
                voice.pos++
                voice.level *= voice.fade
                if (voice.pos >= voice.data.size || voice.level < 1e-3f) voices.removeAt(v) else v++
            }
            reverb.process(send)
            out[2 * i] = softClip(l + reverb.outL)
            out[2 * i + 1] = softClip(r + reverb.outR)
        }
        framesRendered = start + frames
    }

    // ------------------------------------------------------------------ internals

    private fun restartTabla() {
        matra = 0; nextSub = 0; progress = 0.0; cycleCount = 0
    }

    private fun tickTabla(bank: TablaBank, advance: Double) {
        val t = taal
        while (true) {
            if (matra >= t.beats) { matra = 0; nextSub = 0 }
            val subs = t.matras[matra]
            if (nextSub < subs.size && progress >= nextSub.toDouble() / subs.size) {
                if (nextSub == 0) { currentMatra = matra; logBeat(matra) }
                fire(bank, subs[nextSub], matra, nextSub)
                nextSub++
                continue
            }
            if (progress >= 1.0) {
                progress -= 1.0
                matra++
                nextSub = 0
                if (matra >= t.beats) { matra = 0; cycleCount++ }
                continue
            }
            break
        }
        progress += advance
    }

    private fun fire(bank: TablaBank, bol: String, matra: Int, sub: Int) {
        if (Bols.isRest(bol)) return
        val strokes = Bols.strokes(bol) ?: return
        var vel = 0.86f
        if (matra == 0 && sub == 0) vel = 1f                 // weight on sam
        else if (sub == 0 && taal.markAt(matra) != null) vel = 0.93f   // start of a vibhag
        if (sub > 0) vel *= if (sub % 2 == 1) 0.72f else 0.82f   // fast inner strokes are lighter
        vel *= 0.93f + rnd.nextFloat() * 0.1f
        for (s in strokes) {
            val drum = if (s.bayan) BAYAN else DAYAN
            // A new stroke changes what the hand is doing on that drum: closed strokes
            // choke the previous ring at once; open ones let it die quickly.
            damp(drum, if (s.closed) 0.01 else if (s.bayan) 0.07 else 0.09)
            val data = bank.pick(s, vel, rnd)
            // Bayan slightly left, dayan slightly right; the hands are never perfectly together.
            val pan = if (s.bayan) -0.3f else 0.25f
            val delayMs = if (s.bayan) rnd.nextDouble() * 6.0 else rnd.nextDouble() * 1.5
            val gain = vel * vel
            addVoice(Voice(data, gain, drum, panL(pan), panR(pan), (delayMs * sampleRate / 1000).toInt()))
        }
    }

    private fun tickTanpura(bank: TanpuraBank, cycleLen: Double) {
        while (nextString < 4 && tanpuraPos >= pluckAt[nextString] * cycleLen) {
            val p = stringPan[nextString]
            addVoice(Voice(bank.strings[nextString], stringGain[nextString], TANPURA, panL(p), panR(p), 0))
            nextString++
        }
        tanpuraPos += 1.0
        if (tanpuraPos >= cycleLen) { tanpuraPos -= cycleLen; nextString = 0 }
    }

    private fun panL(p: Float) = kotlin.math.sqrt((1 - p) / 2) * 1.41f
    private fun panR(p: Float) = kotlin.math.sqrt((1 + p) / 2) * 1.41f

    private fun addVoice(v: Voice) {
        if (voices.size >= maxVoices) voices.removeAt(0)
        voices += v
    }

    /** Fades out every sounding voice of [drum] with time constant [tau] seconds. */
    private fun damp(drum: Int, tau: Double) {
        val f = exp(-1.0 / (tau * sampleRate)).toFloat()
        for (v in voices) if (v.drum == drum && v.fade > f) v.fade = f
    }

    private fun softClip(x: Float): Float {
        val c = x.coerceIn(-3f, 3f)
        return c * (27f + c * c) / (27f + 9f * c * c)
    }

    private fun rebuildTabla() {
        val gen = tablaGen.incrementAndGet()
        val hz = tablaSaHz(key, cents)
        builder.execute {
            if (gen != tablaGen.get()) return@execute
            val bank = TablaBank.build(sampleRate, hz)
            if (gen == tablaGen.get()) tablaBank = bank
        }
    }

    private fun rebuildTanpura() {
        val gen = tanpuraGen.incrementAndGet()
        val hz = tablaSaHz(key, cents) / 2      // tanpura Sa an octave below the dayan
        val t = tuning
        builder.execute {
            if (gen != tanpuraGen.get()) return@execute
            val bank = TanpuraBank.build(sampleRate, hz, t)
            if (gen == tanpuraGen.get()) tanpuraBank = bank
        }
    }
}

/**
 * Small-room reverb: a 4-line feedback delay network with a Householder matrix and
 * high-frequency damping in the loop. Mono in, stereo out.
 */
private class Reverb(sr: Int) {
    private val lengths = intArrayOf(1427, 1871, 2339, 2797).map { (it * sr / 48000.0).toInt() }
    private val lines = lengths.map { FloatArray(it) }
    private val idx = IntArray(4)
    private val lp = FloatArray(4)
    private val rt60 = 0.55
    private val gains = lengths.map { (10.0.pow(-3.0 * it / (sr * rt60))).toFloat() }
    private val damping = 0.42f
    // Short pre-delay so the room sits behind the dry hit.
    private val pre = FloatArray((0.012 * sr).toInt())
    private var preIdx = 0
    var outL = 0f; private set
    var outR = 0f; private set

    fun process(x: Float) {
        val input = pre[preIdx]
        pre[preIdx] = x
        preIdx = (preIdx + 1) % pre.size
        val o0 = lines[0][idx[0]]; val o1 = lines[1][idx[1]]
        val o2 = lines[2][idx[2]]; val o3 = lines[3][idx[3]]
        outL = (o0 + o2) * 0.5f
        outR = (o1 + o3) * 0.5f
        val sum = (o0 + o1 + o2 + o3) * 0.5f
        feed(0, o0 - sum, input)
        feed(1, o1 - sum, input)
        feed(2, o2 - sum, input)
        feed(3, o3 - sum, input)
    }

    private fun feed(k: Int, mixed: Float, input: Float) {
        lp[k] += (mixed - lp[k]) * (1 - damping)
        lines[k][idx[k]] = input + lp[k] * gains[k]
        idx[k] = if (idx[k] + 1 == lines[k].size) 0 else idx[k] + 1
    }
}
