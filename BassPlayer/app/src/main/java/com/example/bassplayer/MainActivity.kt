package com.example.bassplayer

import android.content.Context
import android.os.*
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private lateinit var vibrator: Vibrator
    private val detector = BassDetector()
    private val handler = Handler(Looper.getMainLooper())

    private var enabled = true
    private var intensity = 0.7f
    private var delayMs = 0
    private var baseMs = 0L // position where the current audio run started

    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        baseMs = 0
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.play()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (player.isPlaying) {
                val now = player.currentPosition - baseMs
                while (true) {
                    val hit = detector.hits.peek() ?: break
                    if (hit.timeMs + delayMs > now) break
                    detector.hits.poll()
                    // Skip stale hits instead of firing them in a burst
                    if (enabled && now - hit.timeMs - delayMs < 80) buzz(hit.strength)
                }
            }
            handler.postDelayed(this, 10)
        }
    }

    private fun buzz(strength: Float) {
        val amplitude = (strength * intensity * 255).toInt().coerceAtMost(255)
        if (amplitude < 1) return
        val value = if (vibrator.hasAmplitudeControl()) amplitude
                    else VibrationEffect.DEFAULT_AMPLITUDE
        vibrator.vibrate(VibrationEffect.createOneShot(40, value))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        val factory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf(TeeAudioProcessor(detector)))
                .build()
        }
        player = ExoPlayer.Builder(this, factory).build()
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                baseMs = newPosition.positionMs
            }
        })

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        val view = PlayerView(this).also { it.player = player }
        root.addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(Button(this).apply {
            text = "Open video"
            setOnClickListener { pick.launch(arrayOf("video/*")) }
        })
        root.addView(Switch(this).apply {
            text = "Bass haptics"
            isChecked = true
            setOnCheckedChangeListener { _, on -> enabled = on }
        })
        slider(root, "Intensity %", 100, 70) { intensity = it / 100f; "$it" }
        slider(root, "Haptic delay ms", 500, 100) { delayMs = it - 100; "$delayMs" }
        setContentView(root)
    }

    private fun slider(root: LinearLayout, name: String, max: Int, start: Int, apply: (Int) -> String) {
        val label = TextView(this)
        label.text = "$name: ${apply(start)}"
        val bar = SeekBar(this)
        bar.max = max
        bar.progress = start
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                label.text = "$name: ${apply(value)}"
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        root.addView(label)
        root.addView(bar)
    }

    override fun onStart() {
        super.onStart()
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        player.pause()
        vibrator.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}
