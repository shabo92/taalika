package com.taalika.engine

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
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
    private class Voice(val data: FloatArray, val gain: Float, val tabla: Boolean) {
        var pos = 0
        var release = 1f
        var releasing = false
    }
    private val voices = ArrayList<Voice>(64)
    private val maxVoices = 48

    // ---- Sequencer state (audio thread only) ----
    private var matra = 0
    private var nextSub = 0
    private var progress = 0.0
    private var tanpuraPos = 0.0
    private var nextString = 0
    private val pluckAt = doubleArrayOf(0.0, 0.26, 0.46, 0.66)
    private val stringGain = floatArrayOf(0.85f, 0.75f, 0.75f, 1.0f)
    private val rnd = Random(3)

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
    fun stopTabla() = commands.add { tablaPlaying = false; currentMatra = -1; releaseVoices(tabla = true) }
    fun startTanpura() = commands.add { tanpuraPos = 0.0; nextString = 0; tanpuraPlaying = true }
    fun stopTanpura() = commands.add { tanpuraPlaying = false; releaseVoices(tabla = false) }

    /** Blocks until banks for the current settings exist (used by tests and first start). */
    fun awaitReady() { builder.submit {}.get() }

    /**
     * Renders [frames] mono float samples into [out].
     */
    fun render(out: FloatArray, frames: Int) {
        while (true) (commands.poll() ?: break).invoke()
        val tb = tablaBank
        val pb = tanpuraBank
        val bpmNow = bpm
        val advance = bpmNow / (60.0 * sampleRate)
        val cycleLen = tanpuraCycleSec * sampleRate
        val tv = tablaVolume
        val pv = tanpuraVolume
        for (i in 0 until frames) {
            if (tablaPlaying && tb != null) tickTabla(tb, advance)
            if (tanpuraPlaying && pb != null) tickTanpura(pb, cycleLen)
            var tabla = 0f
            var tan = 0f
            var v = 0
            while (v < voices.size) {
                val voice = voices[v]
                val s = voice.data[voice.pos] * voice.gain * voice.release
                if (voice.tabla) tabla += s else tan += s
                voice.pos++
                if (voice.releasing) voice.release *= 0.99985f
                if (voice.pos >= voice.data.size || voice.release < 1e-3f) {
                    voices.removeAt(v)
                } else v++
            }
            out[i] = softClip(tabla * tv + tan * pv)
        }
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
                if (nextSub == 0) currentMatra = matra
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
        val data = bank.samples[bol] ?: return
        var g = 1f
        if (matra == 0 && sub == 0) g *= 1.12f        // a touch of weight on sam
        if (sub > 0) g *= 0.82f                        // fast inner strokes are lighter
        g *= 0.94f + rnd.nextFloat() * 0.12f           // human variation
        addVoice(Voice(data, g, tabla = true))
    }

    private fun tickTanpura(bank: TanpuraBank, cycleLen: Double) {
        while (nextString < 4 && tanpuraPos >= pluckAt[nextString] * cycleLen) {
            addVoice(Voice(bank.strings[nextString], stringGain[nextString], tabla = false))
            nextString++
        }
        tanpuraPos += 1.0
        if (tanpuraPos >= cycleLen) { tanpuraPos -= cycleLen; nextString = 0 }
    }

    private fun addVoice(v: Voice) {
        if (voices.size >= maxVoices) voices.removeAt(0)
        voices += v
    }

    private fun releaseVoices(tabla: Boolean) {
        voices.forEach { if (it.tabla == tabla) it.releasing = true }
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
