@file:OptIn(UnstableApi::class)

package com.xnotes.tube

import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.xnotes.R

/**
 * Keeps a lecture going with the screen off or another app in front, and puts its controls in the
 * notifications and on the lock screen. The playback itself is [TubePlayer]'s; Media3 runs this in
 * the foreground for as long as it plays.
 */
class TubeService : MediaSessionService() {

    override fun onCreate() {
        super.onCreate()
        val notifications = DefaultMediaNotificationProvider.Builder(this).setChannelId("study_tube").setChannelName(R.string.study_tube).build()
        notifications.setSmallIcon(R.drawable.ic_notification_play)
        setMediaNotificationProvider(notifications)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = TubePlayer.session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = TubePlayer.session
        if (session != null) addSession(session)
        super.onStartCommand(intent, flags, startId)
        if (session == null) stopSelf()
        return START_NOT_STICKY // with the process gone there is no playback to come back to
    }

    /** Swiped away from Recents: the lecture stops, and opens where it was left the next time. */
    override fun onTaskRemoved(rootIntent: Intent?) = TubePlayer.close()

    override fun onDestroy() {
        sessions.forEach { removeSession(it) } // the player may outlive this, and be picked up by the next one
        super.onDestroy()
    }
}
