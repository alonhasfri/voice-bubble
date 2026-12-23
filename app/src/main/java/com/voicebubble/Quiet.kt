package com.voicebubble

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Quiet voice: for when you have to whisper or talk softly. The sound is boosted while you talk (so the engine that
 * listens live hears it too), low rumble from holding the phone is taken out, and soft speech counts as speech.
 */
object Quiet {
    /** Your voice was soft in the last recording: the next few get the boost by themselves. */
    @Volatile private var softAt = 0L
    fun noteSoft(soft: Boolean) { softAt = if (soft) System.currentTimeMillis() else 0L }
    fun softLately() = System.currentTimeMillis() - softAt < 10 * 60_000L

    /** Boosts one recording piece by piece. One per recording; feed the pieces in order. */
    class Boost(private val rate: Int = 16000) {
        private var gain = 4f
        private var loud = 0f        // how loud your voice has been lately
        private var floor = 0f       // how loud the room is
        private var lastIn = 0f
        private var lastOut = 0f

        fun apply(buf: ShortArray, n: Int) {
            if (n <= 0) return
            val x = FloatArray(n)
            // High-pass at 120 Hz: whispering has nothing down there, hands on the phone do.
            val a = (1.0 / (1.0 + 2 * Math.PI * 120 / rate)).toFloat()
            var sum = 0.0
            for (i in 0 until n) {
                val v = buf[i] / 32768f
                lastOut = a * (lastOut + v - lastIn); lastIn = v
                x[i] = lastOut; sum += lastOut * lastOut
            }
            val rms = sqrt(sum / n).toFloat()
            floor = if (floor == 0f) rms else if (rms < floor) floor * 0.6f + rms * 0.4f else floor * 0.99f + rms * 0.01f
            // Only your voice sets the boost: in the pauses it stays where it was, so the room isn't turned up.
            if (rms > floor * 1.8f && rms > MIN) loud = if (rms > loud) rms else loud * 0.95f + rms * 0.05f
            val want = if (loud > 0f) (TARGET / loud).coerceIn(1f, MAX_GAIN) else gain
            val from = gain
            // Down fast (no clipping), up slowly.
            gain = if (want < from) want else from + (want - from) * 0.3f
            for (i in 0 until n) {
                val g = from + (gain - from) * i / n
                buf[i] = (soft(x[i] * g) * 32767).toInt().toShort()
            }
        }

        /** Loud peaks are rounded off instead of cut. */
        private fun soft(v: Float): Float = if (abs(v) < 0.7f) v else (if (v > 0) 1 else -1) * (0.7f + 0.3f * tanh((abs(v) - 0.7f) / 0.3f))
    }

    private const val TARGET = 0.09f
    private const val MAX_GAIN = 14f
    private const val MIN = 0.0015f

    /**
     * Soft speech: not loud, but clearly louder than the room around it, for at least 0.3 seconds. Plain silence or
     * steady noise isn't speech, however much it's boosted.
     */
    fun hasSoftSpeech(audio: FloatArray): Boolean {
        val rms = Audio.frameRms(audio)
        if (rms.size < 4) return false
        val sorted = rms.sortedArray()
        val room = sorted[(sorted.size * 0.1).toInt()]
        val need = maxOf(MIN, room * 2f)
        return rms.count { it > need } >= 3
    }
}
