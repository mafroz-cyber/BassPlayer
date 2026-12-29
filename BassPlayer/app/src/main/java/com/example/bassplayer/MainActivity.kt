package com.example.bassplayer

import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.ui.AspectRatioFrameLayout
import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.media.AudioManager
import android.os.*
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.ui.PlayerView
import kotlin.math.abs

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var vibrator: Vibrator
    private val detector = BassDetector()
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private var baseMs = 0L
    private lateinit var bar: LinearLayout
    private lateinit var unlock: Button
    private lateinit var meter: View
    private var locked = false
    private var current: String? = null

    private var enabled = true
    private var threeD = true
    private var intensity = 70
    private var delay = 0
    private var look = 0
    private val looks = arrayOf("Original", "Vivid", "Cinema", "Warm", "Night")

    private fun open(uri: android.net.Uri) {
        savePosition()
        current = uri.toString()
        baseMs = prefs.getLong("pos_$current", 0)
        player.setMediaItem(MediaItem.fromUri(uri), baseMs)
        player.prepare()
        player.play()
    }

    private val subtitle = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val item = player.currentMediaItem ?: return@registerForActivityResult
        uri ?: return@registerForActivityResult
        val type = if (uri.toString().endsWith(".vtt", true)) MimeTypes.TEXT_VTT
                   else MimeTypes.APPLICATION_SUBRIP
        val sub = MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(type).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        baseMs = player.currentPosition
        player.setMediaItem(item.buildUpon().setSubtitleConfigurations(listOf(sub)).build(), baseMs)
        player.prepare()
        player.play()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (player.isPlaying) {
                val now = player.currentPosition - baseMs
                while (true) {
                    val hit = detector.hits.peek() ?: break
                    val due = hit.timeMs + delay
                    if (due > now) break
                    detector.hits.poll()
                    if (enabled && now - due < 80) buzz(hit)
                }
            }
            meter.scaleX = if (player.isPlaying) (detector.level * 3f).coerceAtMost(1f) else 0f
            handler.postDelayed(this, 10)
        }
    }

    /** "3D" feel: each kind of hit gets its own shape and depth. */
    private fun buzz(hit: Hit) {
        val a = (hit.strength * intensity * 2.55f).toInt().coerceAtMost(255)
        if (a < 4) return
        val effect = if (!vibrator.hasAmplitudeControl()) {
            VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE)
        } else if (!threeD) {
            VibrationEffect.createOneShot(40, a)
        } else when (hit.kind) {
            Kind.RUMBLE -> VibrationEffect.createOneShot(120, a)
            Kind.THUD -> VibrationEffect.createWaveform(
                longArrayOf(25, 35), intArrayOf(a, a / 3), -1)
            Kind.BOOM -> VibrationEffect.createWaveform(
                longArrayOf(60, 60, 80, 100), intArrayOf(a, a * 2 / 3, a / 3, a / 6 + 1), -1)
        }
        vibrator.vibrate(effect)
    }

    private fun applyLook() {
        val surface = view.videoSurfaceView as? TextureView ?: return
        val m = ColorMatrix()
        fun tune(sat: Float, contrast: Float, r: Float = 1f, b: Float = 1f) {
            m.setSaturation(sat)
            val t = 128f * (1 - contrast)
            m.postConcat(ColorMatrix(floatArrayOf(
                contrast * r, 0f, 0f, 0f, t,
                0f, contrast, 0f, 0f, t,
                0f, 0f, contrast * b, 0f, t,
                0f, 0f, 0f, 1f, 0f)))
        }
        when (look) {
            1 -> tune(1.35f, 1.08f)
            2 -> tune(1.1f, 1.18f, 1.03f, 0.97f)
            3 -> tune(1.1f, 1f, 1.08f, 0.9f)
            4 -> tune(0.9f, 0.92f, 1f, 0.75f)
        }
        surface.setLayerPaint(Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        enabled = prefs.getBoolean("on", true)
        threeD = prefs.getBoolean("3d", true)
        intensity = prefs.getInt("intensity", 70)
        delay = prefs.getInt("delay", 0)
        look = prefs.getInt("look", 0)
        detector.mode = Mode.values()[prefs.getInt("mode", 0)]
        detector.sensitivity = prefs.getInt("sens", 50)

        val factory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context, enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf(TeeAudioProcessor(detector))).build()
        }
        player = ExoPlayer.Builder(this, factory).build()
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int
            ) { baseMs = newPosition.positionMs }
        })

        view = layoutInflater.inflate(R.layout.player, null) as PlayerView
        view.player = player
        view.setShowSubtitleButton(true)
        bar = LinearLayout(this)
        bar.addView(button("Library") { finish() })
        bar.addView(button("Subtitle") { subtitle.launch(arrayOf("*/*")) })
        bar.addView(button("Fit") {
            view.resizeMode = if (view.resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT)
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
        })
        bar.addView(button("Lock") { lock(true) })
        bar.addView(button("PiP") {
            enterPictureInPictureMode(PictureInPictureParams.Builder().build())
        })
        bar.addView(button("Settings") { settings() })
        unlock = button("Unlock") { lock(false) }
        unlock.visibility = View.GONE
        meter = View(this).apply { setBackgroundColor(0xFFFF5A36.toInt()); scaleX = 0f }
        view.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { if (!locked) bar.visibility = it })
        gestures()
        val root = FrameLayout(this)
        root.addView(view)
        root.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.addView(unlock, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.START))
        root.addView(meter, FrameLayout.LayoutParams(-1, 8, Gravity.BOTTOM))
        setContentView(root)
        applyLook()
        intent.data?.let { open(it) }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, root).apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun lock(on: Boolean) {
        locked = on
        view.useController = !on
        bar.visibility = if (on) View.GONE else View.VISIBLE
        unlock.visibility = if (on) View.VISIBLE else View.GONE
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let { open(it) }
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(inPip, config)
        view.useController = !inPip
        bar.visibility = if (inPip) View.GONE else View.VISIBLE
        meter.visibility = bar.visibility
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(-1)
        background = GradientDrawable().apply { setColor(0x99000000.toInt()); cornerRadius = 48f }
        setOnClickListener { action() }
    }

    /** Double-tap to skip, swipe left side for brightness, right side for volume. */
    private fun gestures() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        var travel = 0f
        val detect = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { travel = 0f; return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (view.isControllerFullyVisible) view.hideController() else view.showController()
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val step = if (e.x < view.width / 2) -10000 else 10000
                player.seekTo((player.currentPosition + step).coerceAtLeast(0))
                return true
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (abs(dy) < abs(dx)) return true
                travel += dy
                if (abs(travel) < 40) return true
                val up = travel > 0
                travel = 0f
                if (e2.x > view.width / 2) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                        AudioManager.FLAG_SHOW_UI)
                } else {
                    val p = window.attributes
                    val now = if (p.screenBrightness < 0) 0.5f else p.screenBrightness
                    p.screenBrightness = (now + if (up) 0.07f else -0.07f).coerceIn(0.02f, 1f)
                    window.attributes = p
                }
                return true
            }
        })
        view.setOnTouchListener { _, e -> if (locked) true else detect.onTouchEvent(e) }
    }

    private fun settings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 24)
        }
        fun toggle(name: String, value: Boolean, set: (Boolean) -> Unit) {
            box.addView(Switch(this).apply {
                text = name
                isChecked = value
                setOnCheckedChangeListener { _, v -> set(v); save() }
            })
        }
        fun slider(name: String, min: Int, max: Int, value: Int, set: (Int) -> Unit) {
            val label = TextView(this)
            label.text = "$name: $value"
            val bar = SeekBar(this)
            bar.max = max - min
            bar.progress = value - min
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                    label.text = "$name: ${p + min}"
                    set(p + min); save()
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
            box.addView(label)
            box.addView(bar)
        }
        toggle("Bass haptics", enabled) { enabled = it }
        toggle("3D haptics", threeD) { threeD = it }
        slider("Intensity %", 0, 100, intensity) { intensity = it }
        slider("Bass sensitivity (low = only heavy bass)", 0, 100, detector.sensitivity) {
            detector.sensitivity = it
        }
        slider("Haptic delay ms", -100, 400, delay) { delay = it }
        box.addView(button("Mode: ${detector.mode.name}") {}.apply {
            setOnClickListener {
                detector.mode = Mode.values()[(detector.mode.ordinal + 1) % Mode.values().size]
                text = "Mode: ${detector.mode.name}"
                save()
            }
        })
        box.addView(button("Colour: ${looks[look]}") {}.apply {
            setOnClickListener {
                look = (look + 1) % looks.size
                text = "Colour: ${looks[look]}"
                applyLook()
                save()
            }
        })
        val scroll = ScrollView(this)
        scroll.addView(box)
        AlertDialog.Builder(this).setTitle("Settings").setView(scroll)
            .setPositiveButton("Done", null).show()
    }

    private fun save() {
        prefs.edit().putBoolean("on", enabled).putBoolean("3d", threeD)
            .putInt("sens", detector.sensitivity).putInt("intensity", intensity).putInt("delay", delay)
            .putInt("look", look).putInt("mode", detector.mode.ordinal).apply()
    }

    private fun savePosition() {
        val key = current ?: return
        val end = player.duration
        val pos = player.currentPosition
        // Start over next time if the video was nearly finished
        prefs.edit().putLong("pos_$key", if (end > 0 && pos > end - 5000) 0 else pos).apply()
    }

    override fun onStart() {
        super.onStart()
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        savePosition()
        player.pause()
        vibrator.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}
