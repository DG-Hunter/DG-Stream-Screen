package com.dg.playscreen

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        buildModernUiProgrammatically()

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
    }

    private fun buildModernUiProgrammatically() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        surfaceView = SurfaceView(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        ))

        // Top Floating Control Bar
        topControlBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#CC0B0F19"))
            setPadding(20, 20, 20, 20)
        }

        val btnBack = Button(this).apply {
            text = "⬅"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E293B"))
            setOnClickListener { finish() }
        }
        topControlBar.addView(btnBack, LinearLayout.LayoutParams(110, 100))

        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 0, 16, 0)
        }
        tvChannelName = TextView(this).apply {
            text = "Live TV"
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        tvStatus = TextView(this).apply {
            text = "Connecting..."
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleBox.addView(tvChannelName)
        titleBox.addView(tvStatus)
        topControlBar.addView(titleBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val btnPort = Button(this).apply {
            text = "⏭ Port"
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            setBackgroundColor(Color.parseColor("#1E293B"))
            setOnClickListener {
                if (fallbackUrls.isNotEmpty()) {
                    fallbackIndex = (fallbackIndex + 1) % fallbackUrls.size
                    startPlayback()
                }
            }
        }
        val portLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 100).apply { rightMargin = 10 }
        topControlBar.addView(btnPort, portLp)

        val btnRotate = Button(this).apply {
            text = "🔄"
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E293B"))
            setOnClickListener {
                isLandscape = !isLandscape
                requestedOrientation = if (isLandscape) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
            }
        }
        val rotLp = LinearLayout.LayoutParams(105, 100).apply { rightMargin = 10 }
        topControlBar.addView(btnRotate, rotLp)

        val btnVlc = Button(this).apply {
            text = "📺 VLC/MX"
            textSize = 11f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0284C7"))
            setOnClickListener { openInExternalPlayer() }
        }
        topControlBar.addView(btnVlc, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 100))

        root.addView(topControlBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        ))

        // Bottom Bar
        bottomControlBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#CC0B0F19"))
            setPadding(20, 20, 20, 20)
        }
        btnPlayPause = Button(this).apply {
            text = "⏸ Pause"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E293B"))
            setOnClickListener {
                try {
                    val mp = mediaPlayer ?: return@setOnClickListener
                    if (mp.isPlaying) {
                        mp.pause()
                        text = "▶ Play"
                    } else {
                        mp.start()
                        text = "⏸ Pause"
                    }
                } catch (_: Throwable) {}
            }
        }
        bottomControlBar.addView(btnPlayPause, LinearLayout.LayoutParams(320, 105))

        root.addView(bottomControlBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))

        surfaceView.setOnClickListener {
            controlsVisible = !controlsVisible
            val vis = if (controlsVisible) View.VISIBLE else View.GONE
            topControlBar.visibility = vis
            bottomControlBar.visibility = vis
        }

        setContentView(root)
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

            private var exoPlayer: com.google.android.exoplayer2.ExoPlayer? = null
    private var urlsInitialized = false

        private fun startPlayback() {
        if (!isSurfaceReady) return

        val rawUrl = intent.getStringExtra("STREAM_URL") ?: ""
        val rawReply = intent.getStringExtra("RAW_REPLY") ?: ""
        val progId = intent.getStringExtra("PROGRAM_ID") ?: ""
        if (rawReply.isNotEmpty() && !urlsInitialized) {
            android.app.AlertDialog.Builder(this)
                .setTitle("STB Stream Scan")
                .setMessage(rawReply)
                .setPositiveButton("OK", null)
                .show()
        }

        if (!urlsInitialized) {
            urlsInitialized = true
            fallbackUrls.clear()
            if (rawUrl.isNotEmpty()) {
                fallbackUrls.add(rawUrl)
            }
            if (stbIp.isNotEmpty()) {
                if (progId.isNotEmpty()) {
                    fallbackUrls.add("http://$stbIp:8000/$progId")
                }
                fallbackUrls.add("http://$stbIp:8000/stream.ts")
                fallbackUrls.add("http://$stbIp:8000/")
            }
        }

        if (fallbackUrls.isEmpty()) return

        currentStreamUrl = fallbackUrls[fallbackIndex]
        tvStatus.text = if (rawReply.isNotEmpty()) {
            "STB: ${rawReply.take(55)} | $currentStreamUrl"
        } else {
            "Connecting (${fallbackIndex + 1}/${fallbackUrls.size}): $currentStreamUrl"
        }

        try {
            releasePlayer()
            val httpFactory = com.google.android.exoplayer2.upstream.DefaultHttpDataSource.Factory()
                .setUserAgent("Lavf/58.76.100")
                .setAllowCrossProtocolRedirects(true)

            exoPlayer = com.google.android.exoplayer2.ExoPlayer.Builder(this)
                .setMediaSourceFactory(com.google.android.exoplayer2.source.DefaultMediaSourceFactory(httpFactory))
                .build().also { exo ->
                exo.setVideoSurfaceView(surfaceView)
                val mediaItem = com.google.android.exoplayer2.MediaItem.fromUri(Uri.parse(currentStreamUrl))
                exo.setMediaItem(mediaItem)
                exo.playWhenReady = true

                exo.addListener(object : com.google.android.exoplayer2.Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            com.google.android.exoplayer2.Player.STATE_BUFFERING ->
                                tvStatus.text = "Buffering • $currentStreamUrl"
                            com.google.android.exoplayer2.Player.STATE_READY -> {
                                tvStatus.text = "Live • $currentStreamUrl"
                                btnPlayPause.text = "⏸ Pause"
                            }
                            else -> {}
                        }
                    }

                    override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                        if (fallbackIndex + 1 < fallbackUrls.size) {
                            fallbackIndex++
                            startPlayback()
                        } else {
                            tvStatus.text = "Error (${error.errorCodeName}) • Try VLC/MX"
                        }
                    }
                })
                exo.prepare()
            }
        } catch (e: Throwable) {
            tvStatus.text = "Init error: ${e.message}"
        }
    }

        private fun openInExternalPlayer() {
        releasePlayer()
        val urlToOpen = if (currentStreamUrl.isNotEmpty()) currentStreamUrl else "http://$stbIp:8000/"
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
            exoPlayer?.release()
            exoPlayer = null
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
