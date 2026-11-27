package com.aldanmaz.a800setest

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView

class MainActivity : AppCompatActivity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var status: TextView
    private val streamUrl = "rtsp://192.168.1.1/liveRTSP/livestream/12"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101010.toInt())
        }
        status = TextView(this).apply {
            text = "70mai A800 SE — RTSP kamera testi"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 8)
        }
        playerView = PlayerView(this).apply {
            useController = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val buttons = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
        }
        val play = Button(this).apply {
            text = "Bağlan / Yenile"
            setOnClickListener { startStream() }
        }
        val stop = Button(this).apply {
            text = "Durdur"
            setOnClickListener { releasePlayer(); status.text = "Yayın durduruldu" }
        }
        buttons.addView(play)
        buttons.addView(stop)
        root.addView(status)
        root.addView(playerView)
        root.addView(buttons)
        setContentView(root)
        startStream()
    }

    private fun startStream() {
        releasePlayer()
        status.text = "Kameraya bağlanılıyor: 192.168.1.1"
        val exo = ExoPlayer.Builder(this).build()
        player = exo
        playerView.player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                status.text = when (playbackState) {
                    Player.STATE_BUFFERING -> "Görüntü bekleniyor…"
                    Player.STATE_READY -> "Yayın bağlı"
                    Player.STATE_ENDED -> "Yayın sona erdi"
                    else -> "Kameraya bağlanılıyor…"
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                status.text = "Bağlantı hatası: ${error.errorCodeName}"
            }
        })
        val item = MediaItem.fromUri(Uri.parse(streamUrl))
        val source = RtspMediaSource.Factory().createMediaSource(item)
        exo.setMediaSource(source)
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun releasePlayer() {
        playerView.player = null
        player?.release()
        player = null
    }

    override fun onStop() {
        super.onStop()
        releasePlayer()
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }
}
