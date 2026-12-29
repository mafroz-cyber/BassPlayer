package com.example.bassplayer

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

enum class Kind { RUMBLE, THUD, BOOM }
enum class Mode(val floor: Float, val rise: Float, val voice: Float) {
    MOVIE(0.06f, 1.4f, 0.8f), MUSIC(0.045f, 1.25f, 0.4f), GAMING(0.045f, 1.35f, 0.6f)
}
/** timeMs is measured from the last audio flush (start or seek). */
data class Hit(val timeMs: Long, val strength: Float, val kind: Kind)

@UnstableApi
class BassDetector : TeeAudioProcessor.AudioBufferSink {
    val hits = ConcurrentLinkedQueue<Hit>()
    @Volatile var mode = Mode.MOVIE
    @Volatile var sensitivity = 50
    @Volatile var level = 0f
    private var peak = 0f

    private var rate = 48000
    private var channels = 2
    private var pcm16 = true
    private var aBass = 0f; private var aLow = 0f; private var aHigh = 0f
    private var b1 = 0f; private var b2 = 0f; private var v1 = 0f; private var v2 = 0f
    private var bassSum = 0f; private var voiceSum = 0f
    private var count = 0
    private var frames = 0L
    private var average = 0f
    private var lastMs = -1000L

    private fun coef(hz: Int) = 1f - exp(-2.0 * PI * hz / rate).toFloat()

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        rate = sampleRateHz; channels = channelCount
        pcm16 = encoding == C.ENCODING_PCM_16BIT
        aBass = coef(150); aLow = coef(300); aHigh = coef(2500)
        b1 = 0f; b2 = 0f; v1 = 0f; v2 = 0f; bassSum = 0f; voiceSum = 0f
        count = 0; frames = 0; average = 0f; lastMs = -1000; peak = 0f; level = 0f
        hits.clear()
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (!pcm16) return
        val data = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        while (data.remaining() >= channels) {
            var mono = 0f
            repeat(channels) { mono += data.get() / 32768f }
            mono /= channels
            b1 += aBass * (mono - b1); b2 += aBass * (b1 - b2)
            v1 += aLow * (mono - v1); v2 += aHigh * (mono - v2)
            val voice = v2 - v1 // roughly 300-2500 Hz
            bassSum += b2 * b2; voiceSum += voice * voice
            frames++
            if (++count >= rate / 50) analyse()
        }
    }

    private fun analyse() {
        val bass = sqrt(bassSum / count)
        val voice = sqrt(voiceSum / count)
        val time = (frames - count) * 1000 / rate
        val m = mode
        level = bass
        // Hit only on strong bass: above a fixed floor AND near the recent peak
        peak = maxOf(bass, peak * 0.995f)
        val floor = m.floor * (3f - sensitivity * 0.025f)
        if (bass > floor && bass > peak * 0.55f && bass > voice * m.voice) {
            val strength = (bass * 3f).coerceAtMost(1f)
            if (bass > average * m.rise && time - lastMs >= 120) {
                hits.add(Hit(time, strength, if (bass > 0.22f) Kind.BOOM else Kind.THUD))
                lastMs = time
            } else if (bass > floor * 1.6f && time - lastMs >= 200) {
                hits.add(Hit(time, strength * 0.5f, Kind.RUMBLE))
                lastMs = time
            }
        }
        average = average * 0.9f + bass * 0.1f
        bassSum = 0f; voiceSum = 0f; count = 0
    }
}
