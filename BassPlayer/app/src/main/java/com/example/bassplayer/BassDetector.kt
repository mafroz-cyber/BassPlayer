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

/** timeMs is measured from the last audio flush (start or seek). */
data class Hit(val timeMs: Long, val strength: Float)

@UnstableApi
class BassDetector : TeeAudioProcessor.AudioBufferSink {
    val hits = ConcurrentLinkedQueue<Hit>()

    private var rate = 48000
    private var channels = 2
    private var pcm16 = true
    private var alpha = 0f
    private var low1 = 0f
    private var low2 = 0f
    private var frames = 0L
    private var sum = 0f
    private var count = 0
    private var average = 0f
    private var lastHitMs = -1000L

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        rate = sampleRateHz
        channels = channelCount
        pcm16 = encoding == C.ENCODING_PCM_16BIT
        // Low-pass at about 150 Hz
        alpha = 1f - exp(-2.0 * PI * 150 / rate).toFloat()
        low1 = 0f; low2 = 0f; frames = 0; sum = 0f; count = 0
        average = 0f; lastHitMs = -1000
        hits.clear()
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (!pcm16) return
        val data = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val window = rate / 50 // 20 ms
        while (data.remaining() >= channels) {
            var mono = 0f
            repeat(channels) { mono += data.get() / 32768f }
            mono /= channels
            low1 += alpha * (mono - low1)
            low2 += alpha * (low1 - low2)
            sum += low2 * low2
            frames++
            if (++count >= window) analyse()
        }
    }

    private fun analyse() {
        val level = sqrt(sum / count)
        val timeMs = (frames - count) * 1000 / rate
        // A hit is loud enough AND clearly above the recent average
        if (level > 0.06f && level > average * 1.4f && timeMs - lastHitMs >= 90) {
            hits.add(Hit(timeMs, (level * 3f).coerceAtMost(1f)))
            lastHitMs = timeMs
        }
        average = average * 0.9f + level * 0.1f
        sum = 0f
        count = 0
    }
}
