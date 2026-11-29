package cl.jxr.aeriolite

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build

/**
 * Phone: while something plays here (also in picture in picture), the system media player shows it:
 * notification, lock screen and the phone's live pill at the top. Play/pause work from there.
 */
class PhoneMedia(private val context: Context, private val onPlay: () -> Unit, private val onPause: () -> Unit) {
    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val session = MediaSession(context, "tvod").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() = this@PhoneMedia.onPlay()
            override fun onPause() = this@PhoneMedia.onPause()
            override fun onStop() = this@PhoneMedia.onPause()
        })
    }
    private var shown = false

    fun update(title: String, subtitle: String, art: Bitmap?, playing: Boolean, live: Boolean) {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            session.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
                .apply { if (art != null) putBitmap(MediaMetadata.METADATA_KEY_ART, art) }
                .putLong(MediaMetadata.METADATA_KEY_DURATION, if (live) -1L else 0L)
                .build())
            session.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build())
            session.isActive = true
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reproducción", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setContentIntent(open)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .apply { if (art != null) setLargeIcon(art) }
                .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
                .build()
            nm.notify(ID, n)
            shown = true
        } catch (_: Exception) {
        }
    }

    fun hide() {
        if (!shown) return
        shown = false
        try {
            nm.cancel(ID)
            session.isActive = false
        } catch (_: Exception) {
        }
    }

    fun release() {
        hide()
        try { session.release() } catch (_: Exception) {}
    }

    companion object {
        private const val CHANNEL = "playback"
        private const val ID = 31
    }
}
