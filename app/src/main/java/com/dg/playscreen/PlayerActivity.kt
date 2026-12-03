package com.dg.playscreen

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class PlayerActivity : Activity(), SurfaceHolder.Callback {

    private var mediaPlayer: MediaPlayer? = null
    private lateinit var surfaceView: SurfaceView
    private var surfaceHolder: SurfaceHolder? = null
    private lateinit var tvChannelName: TextView
    private lateinit var tvStatus: TextView
    private lateinit var topControlBar: LinearLayout
    private lateinit var bottomControlBar: LinearLayout
    private lateinit var btnPlayPause: Button

    private var currentStreamUrl: String = ""
    private var stbIp: String = ""
    private var fallbackUrls = mutableListOf<String>()
    private var fallbackIndex = 0
    private var isLandscape = false
    private var controlsVisible = true
    private var isSurfaceReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Global crash catcher so the app NEVER force-closes silently
        Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
            runOnUiThread {
                try {
                    AlertDialog.Builder(this)
                        .setTitle("Crash Details")
                        .setMessage("${throwable.javaClass.simpleName}: ${throwable.message}\n${throwable.stackTrace.take(4).joinToString("\n")}")
                        .setPositiveButton("Close") { _, _ -> finish() }
                        .show()
                } catch (_: Throwable) {}
            }
        }

        try {
            setContentView(R.layout.activity_player)

            surfaceView = findViewById(R.id.videoSurfaceView)
            tvChannelName = findViewById(R.id.tvPlayerChannelName)
            tvStatus = findViewById(R.id.tvPlayerStatus)
            topControlBar = findViewById(R.id.topControlBar)
            bottomControlBar = findViewById(R.id.bottomControlBar)
            btnPlayPause = findViewById(R.id.btnPlayPause)

            surfaceHolder = surfaceView.holder
            surfaceHolder?.addCallback(this)

            val channelName = intent.getStringExtra("CHANNEL_NAME") ?: "Live TV"
            val rawUrl = intent.getStringExtra("STREAM_URL") ?: ""
            stbIp = intent.getStringExtra("STB_IP") ?: ""
            val progId = intent.getStringExtra("PROGRAM_ID") ?: ""

            tvChannelName.text = channelName

            if (rawUrl.isNotEmpty()) {
                fallbackUrls.add(rawUrl)
            }
            if (stbIp.isNotEmpty()) {
                val candidates = listOf(
                    "rtsp://$stbIp:554/live",
                    "rtsp://$stbIp:554/$progId",
                    "http://$stbIp:8000/",
                    "http://$stbIp:8080/",
                    "http://$stbIp:8001/"
                )
                for (c in candidates) {
                    if (!fallbackUrls.contains(c)) fallbackUrls.add(c)
                }
            }

            findViewById<Button>(R.id.btnBackPlayer).setOnClickListener { finish() }

            findViewById<Button>(R.id.btnRotateScreen).setOnClickListener {
                isLandscape = !isLandscape
                requestedOrientation = if (isLandscape) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
            }

            findViewById<Button>(R.id.btnNextPort).setOnClickListener {
                if (fallbackUrls.isNotEmpty()) {
                    fallbackIndex = (fallbackIndex + 1) % fallbackUrls.size
                    startPlayback()
                }
            }

            findViewById<Button>(R.id.btnExternalPlayer).setOnClickListener {
                openInExternalPlayer()
            }

            btnPlayPause.setOnClickListener {
                try {
                    val mp = mediaPlayer ?: return@setOnClickListener
                    if (mp.isPlaying) {
                        mp.pause()
                        btnPlayPause.text = "▶ Play"
                    } else {
                        mp.start()
                        btnPlayPause.text = "⏸ Pause"
                    }
                } catch (_: Throwable) {}
            }

            surfaceView.setOnClickListener {
                controlsVisible = !controlsVisible
                val vis = if (controlsVisible) View.VISIBLE else View.GONE
                topControlBar.visibility = vis
                bottomControlBar.visibility = vis
            }
        } catch (e: Throwable) {
            Toast.makeText(this, "Init Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        isSurfaceReady = true
        startPlayback()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        isSurfaceReady = false
        releasePlayer()
    }

    private fun startPlayback() {
        if (!isSurfaceReady || fallbackUrls.isEmpty()) return

        currentStreamUrl = fallbackUrls[fallbackIndex]
        tvStatus.text = "Connecting (${fallbackIndex + 1}/${fallbackUrls.size}): $currentStreamUrl"

        try {
            releasePlayer()
            mediaPlayer = MediaPlayer().apply {
                setAudioStreamType(AudioManager.STREAM_MUSIC)
                setDisplay(surfaceHolder)
                setDataSource(this@PlayerActivity, Uri.parse(currentStreamUrl))
                setOnPreparedListener { mp ->
                    tvStatus.text = "Live • $currentStreamUrl"
                    btnPlayPause.text = "⏸ Pause"
                    mp.start()
                }
                setOnErrorListener { _, what, extra ->
                    if (fallbackIndex + 1 < fallbackUrls.size) {
                        fallbackIndex++
                        startPlayback()
                    } else {
                        tvStatus.text = "Stream error ($what/$extra). Try VLC / MX button."
                    }
                    true
                }
                prepareAsync()
            }
        } catch (e: Throwable) {
            tvStatus.text = "Playback error: ${e.message}"
        }
    }

    private fun openInExternalPlayer() {
        val urlToOpen = if (currentStreamUrl.isNotEmpty()) currentStreamUrl else "rtsp://$stbIp:554/live"
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(urlToOpen), "video/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(Intent.createChooser(intent, "Open Stream With (VLC / MX Player)"))
        } catch (_: Throwable) {
            Toast.makeText(this, "No external player (VLC / MX) installed", Toast.LENGTH_LONG).show()
        }
    }

    private fun releasePlayer() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.reset()
            mediaPlayer?.release()
            mediaPlayer = null
        } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayer()
    }
}
