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
        if (!isSurfaceReady || stbIp.isEmpty()) return

        val progId = intent.getStringExtra("PROGRAM_ID") ?: ""
        tvStatus.text = "Finding ALi feng stream path..."

        Thread {
            val candidates = listOf(
                "live.ts", "live.sd", "stream.ts", "stream.sd",
                "0.ts", "0.sd", "1.ts", "tv.ts", "dvb.ts",
                "$progId.ts", "$progId.sd", progId, "live", "0", ""
            ).filter { it.isNotEmpty() || it == "" }.distinct()

            var foundUrl = ""
            val logReport = StringBuilder()

            for (path in candidates) {
                val testUrl = "rtsp://$stbIp:554/$path"
                try {
                    val sock = java.net.Socket()
                    sock.connect(java.net.InetSocketAddress(stbIp, 554), 1200)
                    sock.soTimeout = 1200
                    val req = "DESCRIBE $testUrl RTSP/1.0\r\nCSeq: 1\r\nAccept: application/sdp\r\nUser-Agent: Lavf58.76.100\r\n\r\n"
                    sock.getOutputStream().write(req.toByteArray())
                    sock.getOutputStream().flush()

                    val buf = ByteArray(1024)
                    val len = sock.getInputStream().read(buf)
                    sock.close()
                    if (len > 0) {
                        val resp = String(buf, 0, len)
                        val firstLine = resp.lines().firstOrNull() ?: ""
                        logReport.append("/$path -> $firstLine\n")
                        if (resp.contains("200 OK")) {
                            foundUrl = testUrl
                            break
                        }
                    }
                } catch (_: Exception) {}
            }

            runOnUiThread {
                if (foundUrl.isNotEmpty()) {
                    currentStreamUrl = foundUrl
                    tvStatus.text = "Found: $foundUrl • Playing..."
                    playRtspWithExo(foundUrl)
                } else {
                    tvStatus.text = "No 200 OK path matched."
                    android.app.AlertDialog.Builder(this@PlayerActivity)
                        .setTitle("ALi feng DESCRIBE Results")
                        .setMessage(logReport.toString())
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }.start()
    }

    private fun playRtspWithExo(url: String) {
        try {
            releasePlayer()
            exoPlayer = com.google.android.exoplayer2.ExoPlayer.Builder(this).build().also { exo ->
                exo.setVideoSurfaceView(surfaceView)
                val mediaItem = com.google.android.exoplayer2.MediaItem.fromUri(Uri.parse(url))
                val rtspSource = com.google.android.exoplayer2.source.rtsp.RtspMediaSource.Factory()
                    .setForceUseRtpTcp(true)
                    .createMediaSource(mediaItem)
                exo.setMediaSource(rtspSource)
                exo.playWhenReady = true
                exo.addListener(object : com.google.android.exoplayer2.Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == com.google.android.exoplayer2.Player.STATE_READY) {
                            tvStatus.text = "Live • $url"
                            btnPlayPause.text = "⏸ Pause"
                        }
                    }
                    override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                        tvStatus.text = "Play error (${error.errorCodeName}) • Try VLC/MX"
                    }
                })
                exo.prepare()
            }
        } catch (e: Throwable) {
            tvStatus.text = "Exo error: ${e.message}"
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
