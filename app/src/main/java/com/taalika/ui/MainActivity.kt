package com.taalika.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import com.taalika.R
import com.taalika.engine.TaalEngine
import com.taalika.engine.Taals
import com.taalika.engine.TanpuraTuning
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private lateinit var engine: TaalEngine
    private lateinit var audio: AudioOutput
    private lateinit var prefs: SharedPreferences
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var beats: BeatView
    private lateinit var position: TextView
    private lateinit var status: TextView
    private lateinit var bpmText: TextView
    private lateinit var layaText: TextView
    private lateinit var tempoSeek: SeekBar
    private lateinit var tablaBtn: Button
    private lateinit var tanpuraBtn: Button
    private lateinit var fineLabel: TextView
    private lateinit var speedLabel: TextView

    private var key = 1
    private var cents = 0
    private var ignoreSeek = false
    private val taps = ArrayDeque<Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences("taalika", MODE_PRIVATE)

        engine = TaalEngine(AudioOutput.nativeSampleRate())
        audio = AudioOutput(engine)

        beats = findViewById(R.id.beats)
        position = findViewById(R.id.position)
        status = findViewById(R.id.status)
        bpmText = findViewById(R.id.bpm)
        layaText = findViewById(R.id.laya)
        tempoSeek = findViewById(R.id.tempoSeek)
        tablaBtn = findViewById(R.id.tablaPlay)
        tanpuraBtn = findViewById(R.id.tanpuraPlay)
        fineLabel = findViewById(R.id.fineLabel)
        speedLabel = findViewById(R.id.speedLabel)

        setupTaal()
        setupTempo()
        setupPitch()
        setupTanpura()
        setupMix()

        tablaBtn.setOnClickListener {
            if (engine.tablaPlaying) engine.stopTabla() else engine.startTabla()
            handler.postDelayed({ refreshButtons() }, 30)
        }
        tanpuraBtn.setOnClickListener {
            if (engine.tanpuraPlaying) engine.stopTanpura() else engine.startTanpura()
            handler.postDelayed({ refreshButtons() }, 30)
        }
        refreshButtons()
    }

    override fun onStart() {
        super.onStart()
        audio.start()
        handler.post(ticker)
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(ticker)
        // Keep playing in the background only if something is sounding.
        if (!engine.tablaPlaying && !engine.tanpuraPlaying) audio.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        audio.stop()
    }

    // ------------------------------------------------------------------ sections

    private fun setupTaal() {
        val spinner = findViewById<Spinner>(R.id.taalSpinner)
        spinner.adapter = adapter(Taals.all.map { "${it.name}  ·  ${it.beats} matras" })
        val saved = prefs.getString("taal", Taals.all[0].name)
        val idx = Taals.all.indexOfFirst { it.name == saved }.coerceAtLeast(0)
        spinner.setSelection(idx)
        applyTaal(idx, initial = true)
        spinner.onItemSelectedListener = onSelected { applyTaal(it, initial = false) }
    }

    private fun applyTaal(idx: Int, initial: Boolean) {
        val t = Taals.all[idx]
        engine.selectTaal(t)
        beats.taal = t
        val savedTaal = prefs.getString("taal", null)
        if (!initial && savedTaal != t.name) setBpm(t.defaultBpm.toDouble())
        prefs.edit().putString("taal", t.name).apply()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTempo() {
        setBpm(prefs.getFloat("bpm", 120f).toDouble())
        mapOf(R.id.minus5 to -5, R.id.minus1 to -1, R.id.plus1 to 1, R.id.plus5 to 5).forEach { (id, step) ->
            val b = findViewById<Button>(id)
            // Tap to step once; hold to keep stepping.
            val repeat = object : Runnable {
                override fun run() { setBpm(engine.bpm.roundToInt() + step.toDouble()); handler.postDelayed(this, 90) }
            }
            b.setOnTouchListener { v, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.isPressed = true
                        setBpm(engine.bpm.roundToInt() + step.toDouble())
                        handler.postDelayed(repeat, 450)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.isPressed = false
                        handler.removeCallbacks(repeat)
                    }
                }
                true
            }
        }
        tempoSeek.setOnSeekBarChangeListener(onSeek { p -> if (!ignoreSeek) setBpm(seekToBpm(p), fromSeek = true) })
        findViewById<Button>(R.id.tap).setOnClickListener { tap() }
    }

    // Logarithmic slider so slow vilambit and fast drut tempos are both easy to set.
    private fun seekToBpm(p: Int): Double =
        (TaalEngine.MIN_BPM * (TaalEngine.MAX_BPM.toDouble() / TaalEngine.MIN_BPM).pow(p / 1000.0)).roundToInt().toDouble()

    private fun bpmToSeek(b: Double): Int =
        (1000 * ln(b / TaalEngine.MIN_BPM) / ln(TaalEngine.MAX_BPM.toDouble() / TaalEngine.MIN_BPM)).roundToInt()

    private fun setBpm(b: Double, fromSeek: Boolean = false) {
        engine.bpm = b
        val v = engine.bpm
        bpmText.text = v.roundToInt().toString()
        layaText.text = getString(R.string.laya_fmt, TaalEngine.layaName(v))
        if (!fromSeek) {
            ignoreSeek = true
            tempoSeek.progress = bpmToSeek(v)
            ignoreSeek = false
        }
        prefs.edit().putFloat("bpm", v.toFloat()).apply()
    }

    private fun tap() {
        val now = SystemClock.elapsedRealtime()
        if (taps.isNotEmpty() && now - taps.last() > 2500) taps.clear()
        taps.addLast(now)
        while (taps.size > 5) taps.removeFirst()
        if (taps.size >= 2) {
            val avg = (taps.last() - taps.first()).toDouble() / (taps.size - 1)
            setBpm((60000.0 / avg).roundToInt().toDouble())
        }
    }

    private fun setupPitch() {
        key = prefs.getInt("key", 1)
        cents = prefs.getInt("cents", 0)
        val keySpinner = findViewById<Spinner>(R.id.keySpinner)
        keySpinner.adapter = adapter(TaalEngine.KEY_NAMES.mapIndexed { i, n ->
            val hz = TaalEngine.tablaSaHz(i, 0.0)
            "Sa = $n   (tabla ${hz.roundToInt()} Hz)"
        })
        keySpinner.setSelection(key)
        keySpinner.onItemSelectedListener = onSelected {
            if (it != key) { key = it; prefs.edit().putInt("key", key).apply(); engine.setPitch(key, cents.toDouble()) }
        }
        val fine = findViewById<SeekBar>(R.id.fineSeek)
        fine.progress = cents + 50
        updateFineLabel()
        fine.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { cents = p - 50; updateFineLabel() }
            override fun onStartTrackingTouch(s: SeekBar) {}
            // Rebuild sounds once the finger lifts – synthesis takes a moment.
            override fun onStopTrackingTouch(s: SeekBar) {
                prefs.edit().putInt("cents", cents).apply()
                engine.setPitch(key, cents.toDouble())
            }
        })
        engine.setPitch(key, cents.toDouble())
    }

    private fun updateFineLabel() {
        val sign = if (cents > 0) "+" else ""
        fineLabel.text = getString(R.string.fine_fmt, "$sign$cents")
    }

    private fun setupTanpura() {
        val tunings = TanpuraTuning.values()
        val spinner = findViewById<Spinner>(R.id.tuningSpinner)
        spinner.adapter = adapter(tunings.map { it.label })
        val saved = prefs.getString("tuning", TanpuraTuning.PA.name)
        val idx = tunings.indexOfFirst { it.name == saved }.coerceAtLeast(0)
        spinner.setSelection(idx)
        engine.setTanpuraTuning(tunings[idx])
        spinner.onItemSelectedListener = onSelected {
            prefs.edit().putString("tuning", tunings[it].name).apply()
            engine.setTanpuraTuning(tunings[it])
        }

        val speed = findViewById<SeekBar>(R.id.speedSeek)
        // progress 0..80 → cycle 10.0s .. 2.0s (right = faster)
        val cycle = prefs.getFloat("cycle", 4.8f).toDouble()
        speed.progress = ((10.0 - cycle) * 10).roundToInt()
        applySpeed(speed.progress)
        speed.setOnSeekBarChangeListener(onSeek { applySpeed(it) })
    }

    private fun applySpeed(p: Int) {
        val cycle = 10.0 - p / 10.0
        engine.tanpuraCycleSec = cycle
        speedLabel.text = getString(R.string.speed_fmt, String.format("%.1f", cycle))
        prefs.edit().putFloat("cycle", cycle.toFloat()).apply()
    }

    private fun setupMix() {
        val tv = findViewById<SeekBar>(R.id.tablaVol)
        val pv = findViewById<SeekBar>(R.id.tanpuraVol)
        tv.progress = prefs.getInt("tablaVol", 90)
        pv.progress = prefs.getInt("tanpuraVol", 85)
        engine.tablaVolume = tv.progress / 100f
        engine.tanpuraVolume = pv.progress / 100f
        tv.setOnSeekBarChangeListener(onSeek { engine.tablaVolume = it / 100f; prefs.edit().putInt("tablaVol", it).apply() })
        pv.setOnSeekBarChangeListener(onSeek { engine.tanpuraVolume = it / 100f; prefs.edit().putInt("tanpuraVol", it).apply() })
    }

    // ------------------------------------------------------------------ UI refresh

    private val ticker = object : Runnable {
        override fun run() {
            status.text = if (engine.isReady) "" else getString(R.string.preparing)
            // Show the matra that is audible now, not the one the engine just computed.
            val heard = audio.playbackFrame()
            val (m, cycle) = if (heard >= 0) engine.beatAt(heard) else engine.currentMatra to engine.cycleCount
            beats.current = m
            val t = beats.taal
            position.text = if (m >= 0 && t != null && m < t.beats)
                getString(R.string.position_fmt, m + 1, t.beats, cycle + 1)
            else ""
            refreshButtons()
            handler.postDelayed(this, 16)
        }
    }

    private fun refreshButtons() {
        tablaBtn.text = getString(if (engine.tablaPlaying) R.string.stop_tabla else R.string.play_tabla)
        tanpuraBtn.text = getString(if (engine.tanpuraPlaying) R.string.stop_tanpura else R.string.play_tanpura)
        tablaBtn.isActivated = engine.tablaPlaying
        tanpuraBtn.isActivated = engine.tanpuraPlaying
    }

    // ------------------------------------------------------------------ helpers

    private fun adapter(items: List<String>) =
        ArrayAdapter(this, R.layout.spinner_item, items).apply {
            setDropDownViewResource(R.layout.spinner_dropdown_item)
        }

    private inline fun onSelected(crossinline f: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = f(pos)
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    private inline fun onSeek(crossinline f: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user) f(p) }
        override fun onStartTrackingTouch(s: SeekBar) {}
        override fun onStopTrackingTouch(s: SeekBar) {}
    }
}
