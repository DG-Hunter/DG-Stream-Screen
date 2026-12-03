package com.dg.playscreen

import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.SurfaceView
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player

class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var surfaceView: SurfaceView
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        surfaceView = findViewById(R.id.videoSurfaceView)
        tvChannelName = findViewById(R.id.tvPlayerChannelName)
        tvStatus = findViewById(R.id.tvPlayerStatus)
        topControlBar = findViewById(R.id.topControlBar)
        bottomControlBar = findViewById(R.id.bottomControlBar)
        btnPlayPause = findViewById(R.id.btnPlayPause)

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
                initializePlayer()
            }
        }

        findViewById<Button>(R.id.btnExternalPlayer).setOnClickListener {
            openInExternalPlayer()
        }

        btnPlayPause.setOnClickListener {
            val exo = player ?: return@setOnClickListener
            if (exo.isPlaying) {
                exo.pause()
                btnPlayPause.text = "▶ Play"
            } else {
                exo.play()
                btnPlayPause.text = "⏸ Pause"
            }
        }

        surfaceView.setOnClickListener {
            controlsVisible = !controlsVisible
            val vis = if (controlsVisible) View.VISIBLE else View.GONE
            topControlBar.visibility = vis
            bottomControlBar.visibility = vis
        }

        initializePlayer()
    }

    private fun initializePlayer() {
        if (fallbackUrls.isEmpty()) {
            tvStatus.text = "No valid stream URL found"
            return
        }

        currentStreamUrl = fallbackUrls[fallbackIndex]
        tvStatus.text = "Connecting (${fallbackIndex + 1}/${fallbackUrls.size}): $currentStreamUrl"

        try {
            player?.release()
            player = ExoPlayer.Builder(this).build().also { exo ->
                exo.setVideoSurfaceView(surfaceView)
                val mediaItem = MediaItem.fromUri(Uri.parse(currentStreamUrl))
                exo.setMediaItem(mediaItem)
                exo.playWhenReady = true

                exo.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> tvStatus.text = "Buffering stream..."
                            Player.STATE_READY -> {
                                tvStatus.text = "Live • $currentStreamUrl"
                                btnPlayPause.text = "⏸ Pause"
                            }
                            Player.STATE_ENDED -> tvStatus.text = "Stream ended"
                            else -> {}
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (fallbackIndex + 1 < fallbackUrls.size) {
                            fallbackIndex++
                            initializePlayer()
                        } else {
                            tvStatus.text = "Stream error (${error.errorCodeName}). Try VLC / MX."
                        }
                    }
                })

                exo.prepare()
            }
        } catch (e: Throwable) {
            tvStatus.text = "Player error: ${e.message}"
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

    override fun onStop() {
        super.onStop()
        try { player?.pause() } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            player?.release()
            player = null
        } catch (_: Throwable) {}
    }
}
