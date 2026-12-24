package com.voicebubble

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Quiet voice: for when you have to whisper or talk softly. The sound is boosted while you talk (so the engine that
 * listens live hears it too), low rumble from holding the phone is taken out, and soft speech counts as speech.
 */
object Quiet {
    /** You whispered in the last recording: the next ones start out expecting it (until you talk normally again). */
    @Volatile private var softAt = 0L
    fun noteSoft(soft: Boolean) { softAt = if (soft) System.currentTimeMillis() else 0L }
    fun softLately() = System.currentTimeMillis() - softAt < 10 * 60_000L

    /**
     * Listens to one recording piece by piece (100 ms, in order) and boosts it when needed.
     * [always] = the switch is on. Otherwise it decides by itself: whispering is speech without the buzz of your vocal
     * cords, so it doesn't depend on how loud the phone's microphone happens to be. [expect] = you whispered just now.
     */
    class Boost(private val rate: Int = 16000, private val always: Boolean = true, expect: Boolean = false) {
        /** You're whispering right now. */
        @Volatile var whispering = expect
            private set
        /** Only breathy sound so far: wait a moment before sending it anywhere, it may be a whisper that needs the boost. */
        @Volatile var unsure = false
            private set
        private var gain = 4f
        private var loud = 0f        // how loud your voice has been lately
        private var floor = 0f       // how loud the room is
        private var lastIn = 0f
        private var lastOut = 0f
        private var pieces = 0
        private var lifted = always || expect
        private val buzz = ArrayDeque<Boolean>()   // the last pieces with speech in them: did the voice buzz?

        /** Changes [buf] in place. Returns more than 1 once, when the boost just began: what came before needs that much too. */
        fun apply(buf: ShortArray, n: Int): Float {
            if (n <= 0) return 1f
            pieces++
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
            // (The first 0.3 s has the start sound and your finger in it.)
            if (rms > floor * 1.8f && rms > MIN && (always || pieces > 3)) {
                loud = if (rms > loud) rms else loud * 0.95f + rms * 0.05f
                buzz.addLast(buzzes(x, n, rate)); if (buzz.size > WINDOW) buzz.removeFirst()
                val voiced = buzz.count { it }
                if (buzz.size == WINDOW && voiced <= WINDOW / 4) whispering = true
                else if (buzz.size >= 5 && voiced >= buzz.size * 0.6) whispering = false
                unsure = !whispering && !always && buzz.size < WINDOW && voiced == 0
            }
            val on = always || whispering
            var before = 1f
            if (on && !lifted) {
                lifted = true
                gain = if (loud > 0f) (TARGET / loud).coerceIn(1f, MAX_GAIN) else 1f
                before = gain
            }
            if (!on) { if (lifted) { lifted = false; buzz.clear() }; return 1f }
            val want = if (loud > 0f) (TARGET / loud).coerceIn(1f, MAX_GAIN) else gain
            val from = gain
            // Down fast (no clipping), up slowly.
            gain = if (want < from) want else from + (want - from) * 0.3f
            for (i in 0 until n) {
                val g = from + (gain - from) * i / n
                buf[i] = (soft(x[i] * g) * 32767).toInt().toShort()
            }
            return before
        }

        /** The same boost for sound recorded just before it began. */
        fun lift(data: ShortArray, to: Int, by: Float) { for (i in 0 until to) data[i] = (soft(data[i] / 32768f * by) * 32767).toInt().toShort() }

        /** Loud peaks are rounded off instead of cut. */
        private fun soft(v: Float): Float = if (abs(v) < 0.7f) v else (if (v > 0) 1 else -1) * (0.7f + 0.3f * tanh((abs(v) - 0.7f) / 0.3f))
    }

    /** Do your vocal cords buzz in this piece? Then the sound repeats itself 80 to 400 times a second; a whisper doesn't. */
    fun buzzes(x: FloatArray, n: Int, rate: Int = 16000): Boolean {
        val half = n / 2
        for (start in intArrayOf(0, half)) {
            for (lag in rate / 400..minOf(rate / 80, half - 1)) {
                var uu = 0f; var zz = 0f; var uz = 0f
                for (i in start until start + half - lag) { val u = x[i]; val z = x[i + lag]; uu += u * u; zz += z * z; uz += u * z }
                if (uz > 0f && uz * uz > BUZZ * BUZZ * uu * zz) return true
            }
        }
        return false
    }

    private const val BUZZ = 0.55f
    private const val WINDOW = 8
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
