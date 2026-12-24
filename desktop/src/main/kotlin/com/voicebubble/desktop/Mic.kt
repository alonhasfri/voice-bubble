package com.voicebubble.desktop

import com.voicebubble.Quiet
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Mixer
import javax.sound.sampled.TargetDataLine

/** The microphone: 16 kHz mono, what Whisper wants. */
class Mic {
    companion object {
        const val RATE = 16000
        private val format = AudioFormat(RATE.toFloat(), 16, 1, true, false)
        /** At most 30 minutes in one go. */
        private const val MAX = RATE * 60 * 30

        /** Microphones Windows knows about (names), for Settings. */
        fun names(): List<String> = AudioSystem.getMixerInfo().filter { info ->
            runCatching { AudioSystem.getMixer(info).isLineSupported(DataLine.Info(TargetDataLine::class.java, format)) }.getOrDefault(false)
        }.map { it.name }.distinct()

        private fun open(): TargetDataLine {
            val want = App.micName
            val info = DataLine.Info(TargetDataLine::class.java, format)
            val mixer: Mixer? = want?.let { n -> AudioSystem.getMixerInfo().firstOrNull { it.name == n }?.let { AudioSystem.getMixer(it) } }
            val line = (mixer?.takeIf { it.isLineSupported(info) }?.getLine(info) ?: AudioSystem.getLine(info)) as TargetDataLine
            line.open(format, RATE / 5 * 2)
            return line
        }
    }

    private var line: TargetDataLine? = null
    private var samples = FloatArray(RATE * 60)
    @Volatile private var size = 0
    @Volatile var level = 0f; private set
    @Volatile private var running = false
    private var thread: Thread? = null
    private var ears: Quiet.Boost? = null
    /** You whispered (also after stopping). */
    val whispering get() = ears?.whispering == true

    /** Starts listening. Throws when there's no microphone. */
    fun start(quiet: Boolean = false, notice: Boolean = false) {
        val l = open()
        line = l; size = 0; running = true
        val boost = if (quiet || notice) Quiet.Boost(RATE, always = quiet, expect = !quiet && Quiet.softLately()) else null
        ears = boost
        l.start()
        thread = Thread({
            val buf = ByteArray(RATE / 10 * 2)
            val pcm = ShortArray(RATE / 10)
            while (running) {
                val n = l.read(buf, 0, buf.size)
                if (n <= 0) continue
                var sum = 0.0
                for (i in 0 until n / 2) pcm[i] = ((buf[2 * i + 1].toInt() shl 8) or (buf[2 * i].toInt() and 0xFF)).toShort()
                val before = boost?.apply(pcm, n / 2) ?: 1f
                synchronized(this) {
                    if (before > 1f) for (i in 0 until size) samples[i] = (samples[i] * before).coerceIn(-1f, 1f)
                    for (i in 0 until n / 2) {
                        val v = pcm[i] / 32768f
                        if (size >= MAX) break
                        if (size >= samples.size) samples = samples.copyOf(minOf(MAX, samples.size * 2))
                        samples[size++] = v
                        sum += v * v
                    }
                }
                level = Math.sqrt(sum / (n / 2).coerceAtLeast(1)).toFloat()
            }
        }, "mic").apply { isDaemon = true; start() }
    }

    val seconds get() = size / RATE.toFloat()

    /** What's been heard so far (the last [maxSec] seconds), while still listening. */
    fun snapshot(maxSec: Int): FloatArray = synchronized(this) {
        val from = (size - RATE * maxSec).coerceAtLeast(0)
        samples.copyOfRange(from, size)
    }

    /** Stops and gives the recording. */
    fun stop(): FloatArray {
        running = false
        runCatching { line?.stop(); line?.close() }
        thread?.join(500)
        line = null; level = 0f
        return synchronized(this) { samples.copyOf(size) }
    }
}
