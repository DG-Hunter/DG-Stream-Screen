package com.dg.playscreen

import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var tvChannelName: TextView
    private lateinit var tvStatus: TextView
    private lateinit var topControlBar: LinearLayout

    private var currentStreamUrl: String = ""
    private var stbIp: String = ""
    private var fallbackUrls = mutableListOf<String>()
    private var fallbackIndex = 0
    private var isLandscape = false

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.playerView)
        tvChannelName = findViewById(R.id.tvPlayerChannelName)
        tvStatus = findViewById(R.id.tvPlayerStatus)
        topControlBar = findViewById(R.id.topControlBar)

        val channelName = intent.getStringExtra("CHANNEL_NAME") ?: "Live TV"
        val rawUrl = intent.getStringExtra("STREAM_URL") ?: ""
        stbIp = intent.getStringExtra("STB_IP") ?: ""
        val progId = intent.getStringExtra("PROGRAM_ID") ?: ""

        tvChannelName.text = channelName

        // Build list of candidate stream URLs for ALi & GX receivers
        if (rawUrl.isNotEmpty() && !rawUrl.endsWith(":8000/")) {
            fallbackUrls.add(rawUrl)
        }
        if (stbIp.isNotEmpty()) {
            fallbackUrls.add("rtsp://$stbIp:554/live")
            fallbackUrls.add("rtsp://$stbIp:554/$progId")
            fallbackUrls.add("http://$stbIp:8000/")
            fallbackUrls.add("http://$stbIp:8080/")
            fallbackUrls.add("http://$stbIp:8001/")
        }
        if (fallbackUrls.isEmpty() && rawUrl.isNotEmpty()) {
            fallbackUrls.add(rawUrl)
        }

        findViewById<Button>(R.id.btnBackPlayer).setOnClickListener {
            finish()
        }

        findViewById<Button>(R.id.btnRotateScreen).setOnClickListener {
            isLandscape = !isLandscape
            requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }

        findViewById<Button>(R.id.btnExternalPlayer).setOnClickListener {
            openInExternalPlayer()
        }

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            topControlBar.visibility = if (visibility == View.VISIBLE) View.VISIBLE else View.GONE
        })

        initializePlayer()
    }

    private fun initializePlayer() {
        if (fallbackUrls.isEmpty()) {
            tvStatus.text = "No valid stream URL found"
            return
        }

        currentStreamUrl = fallbackUrls[fallbackIndex]
        tvStatus.text = "Connecting: $currentStreamUrl"

        player?.release()
        player = ExoPlayer.Builder(this).build().also { exo ->
            playerView.player = exo
            val mediaItem = MediaItem.fromUri(Uri.parse(currentStreamUrl))
            exo.setMediaItem(mediaItem)
            exo.playWhenReady = true

            exo.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_BUFFERING -> tvStatus.text = "Buffering stream..."
                        Player.STATE_READY -> tvStatus.text = "Live • $currentStreamUrl"
                        Player.STATE_ENDED -> tvStatus.text = "Stream ended"
                        else -> {}
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (fallbackIndex + 1 < fallbackUrls.size) {
                        fallbackIndex++
                        tvStatus.text = "Retrying next stream port (${fallbackIndex + 1}/${fallbackUrls.size})..."
                        initializePlayer()
                    } else {
                        tvStatus.text = "Stream error: ${error.errorCodeName}. Try VLC / MX button."
                    }
                }
            })

            exo.prepare()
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
        } catch (_: Exception) {
            Toast.makeText(this, "No external video player (VLC / MX) installed", Toast.LENGTH_LONG).show()
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
    }
}

