package com.taalika.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import com.taalika.engine.TaalEngine

/** Streams the engine's output to an AudioTrack on a high-priority thread. */
class AudioOutput(private val engine: TaalEngine) {
    @Volatile private var running = false
    @Volatile private var track: AudioTrack? = null
    /** Engine frame that was rendered first into the current track. */
    @Volatile private var baseFrame = 0L
    private val stamp = AudioTimestamp()

    /**
     * Engine frame being heard right now, or -1 if unknown. Uses the hardware timestamp
     * when the device provides one, so it includes the full output latency.
     */
    fun playbackFrame(): Long {
        val t = track ?: return -1
        return try {
            if (t.getTimestamp(stamp) && stamp.framePosition > 0) {
                val elapsed = (System.nanoTime() - stamp.nanoTime) * engine.sampleRate / 1_000_000_000L
                baseFrame + stamp.framePosition + elapsed
            } else {
                // No timestamp yet: frames the mixer has consumed (misses only the last DAC stage).
                baseFrame + (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
            }
        } catch (e: IllegalStateException) { -1 }
    }
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "taal-audio").apply { start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val sr = engine.sampleRate
        val minBytes = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val bufferBytes = maxOf(minBytes * 2, 4096 * 4)
        val builder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sr)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
        if (Build.VERSION.SDK_INT >= 26) builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        val track = builder.build()
        baseFrame = engine.framesRendered
        this.track = track
        val frames = 256
        val block = FloatArray(frames * 2)
        track.play()
        try {
            while (running) {
                engine.render(block, frames)
                track.write(block, 0, block.size, AudioTrack.WRITE_BLOCKING)
            }
        } finally {
            this.track = null
            track.pause()
            track.flush()
            track.release()
        }
    }

    companion object {
        fun nativeSampleRate(): Int =
            AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC).takeIf { it in 8000..96000 } ?: 44100
    }
}
