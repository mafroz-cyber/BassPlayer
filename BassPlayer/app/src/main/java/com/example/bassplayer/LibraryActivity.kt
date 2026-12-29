package com.example.bassplayer

import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.util.LruCache
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.concurrent.thread

class Video(val uri: Uri, val name: String, val folder: String, val ms: Long)

class LibraryActivity : ComponentActivity() {
    private var all = listOf<Video>()
    private var shown = listOf<Video>()
    private var query = ""
    private val thumbs = LruCache<Uri, Bitmap>(60)
    private val permission = if (Build.VERSION.SDK_INT >= 33)
        Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { load() }
    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            play(uri)
        }
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val row = old as? LinearLayout ?: LinearLayout(parent.context).apply {
                setPadding(24, 16, 24, 16)
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0xFF222228.toInt())
                }, LinearLayout.LayoutParams(280, 160))
                addView(TextView(context).apply {
                    setPadding(32, 0, 0, 0); maxLines = 3; setTextColor(-1)
                })
            }
            val video = shown[i]
            (row.getChildAt(1) as TextView).text =
                "${video.name}\n${video.folder} · ${DateUtils.formatElapsedTime(video.ms / 1000)}"
            val image = row.getChildAt(0) as ImageView
            image.tag = video.uri
            image.setImageBitmap(thumbs.get(video.uri))
            if (thumbs.get(video.uri) == null && Build.VERSION.SDK_INT >= 29) thread {
                val bitmap = runCatching {
                    contentResolver.loadThumbnail(video.uri, Size(320, 180), null)
                }.getOrNull() ?: return@thread
                thumbs.put(video.uri, bitmap)
                image.post { if (image.tag == video.uri) image.setImageBitmap(bitmap) }
            }
            return row
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(0xFF0E0E12.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Bass Player"; textSize = 26f; setTextColor(0xFFFF5A36.toInt())
            setPadding(32, 32, 32, 8)
        })
        root.addView(EditText(this).apply {
            hint = "Search videos or folders"; isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable) { query = s.toString(); filter() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        })
        val list = ListView(this)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ -> play(shown[i].uri) }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(Button(this).apply {
            text = "Open file"
            setOnClickListener { pick.launch(arrayOf("video/*")) }
        })
        setContentView(root)
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) ask.launch(permission)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        thread {
            val found = mutableListOf<Video>()
            val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val columns = arrayOf("_id", "_display_name", "bucket_display_name", "duration")
            runCatching {
                contentResolver.query(base, columns, null, null, "date_added DESC")?.use {
                    while (it.moveToNext()) found.add(Video(
                        ContentUris.withAppendedId(base, it.getLong(0)),
                        it.getString(1) ?: "Video", it.getString(2) ?: "", it.getLong(3)))
                }
            }
            runOnUiThread { all = found; filter() }
        }
    }

    private fun filter() {
        shown = all.filter { it.name.contains(query, true) || it.folder.contains(query, true) }
        adapter.notifyDataSetChanged()
    }

    private fun play(uri: Uri) =
        startActivity(Intent(this, MainActivity::class.java).setData(uri))
}
