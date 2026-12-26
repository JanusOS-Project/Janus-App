// SPDX-License-Identifier: GPL-3.0-only
package io.github.troymitchell.janus.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadata;
import android.media.VolumeProvider;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.SystemClock;

/**
 * A player of music for the tests, without a sound: another app with a media session, as all players are.
 * MediaTest and tools/e2e drive it from the shell:
 *
 * <pre>am start-foreground-service -n io.github.troymitchell.janus.debug.test/io.github.troymitchell.janus.player.TestPlayer</pre>
 *
 * begins to play the first song. {@code --es line TEXT} writes a line of the lyrics where the title was, as
 * players do for the display of a car, and an empty one puts the title back. {@code --ez next true} goes to the
 * next song as its own user would, {@code --ez remote true} plays on another device with a volume of its own, and
 * {@code --ez end true} ends it.
 *
 * <p>It is in Java, as it runs in a process of its own: the package with the tests leaves out what the app has
 * already, which is all of Kotlin.
 */
public final class TestPlayer extends Service {
    private static final long ACTIONS = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS;
    /** Title, artist, album. All made up. */
    private static final String[][] SONGS = {
        {"Harbour lights", "The Night Ferries", "Slow water"},
        {"Paper boats", "The Night Ferries", "Slow water"},
        {"Kite over the hill", "Ada and the Looms", "Threads"},
    };
    private static final int EDGE = 640;
    private static final int SPOT = 8;

    private MediaSession session;
    private int song;
    private boolean playing = true;
    private long position;
    private long since;
    private String line = "";

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        since = SystemClock.elapsedRealtime();
        session = new MediaSession(this, "TestPlayer");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                play(true);
            }

            @Override
            public void onPause() {
                play(false);
            }

            @Override
            public void onSkipToNext() {
                skip(1);
            }

            @Override
            public void onSkipToPrevious() {
                skip(-1);
            }
        });
        tellSong();
        tellState();
        session.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(
            new NotificationChannel("player", "Player", NotificationManager.IMPORTANCE_LOW));
        Notification notification = new Notification.Builder(this, "player")
            .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Test Player").build();
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        if (intent.getBooleanExtra("end", false)) {
            stopSelf();
        }
        if (intent.getBooleanExtra("next", false)) {
            skip(1);
        }
        if (intent.hasExtra("line")) {
            line = intent.getStringExtra("line");
            tellSong();
        }
        if (intent.getBooleanExtra("remote", false)) {
            session.setPlaybackToRemote(new VolumeProvider(VolumeProvider.VOLUME_CONTROL_ABSOLUTE, 20, 5) {
                @Override
                public void onSetVolumeTo(int volume) {
                    setCurrentVolume(volume);
                }
            });
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        session.release();
    }

    private void play(boolean on) {
        long now = SystemClock.elapsedRealtime();
        if (playing) {
            position += now - since;
        }
        since = now;
        playing = on;
        tellState();
    }

    private void skip(int by) {
        song = (song + by + SONGS.length) % SONGS.length;
        position = 0;
        since = SystemClock.elapsedRealtime();
        line = "";
        tellSong();
        tellState();
    }

    private void tellSong() {
        String[] about = SONGS[song];
        session.setMetadata(new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, line.isEmpty() ? about[0] : line)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, about[1])
            .putString(MediaMetadata.METADATA_KEY_ALBUM, about[2])
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "song-" + song)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, 200_000 + song * 10_000L)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover())
            .build());
    }

    private void tellState() {
        session.setPlaybackState(new PlaybackState.Builder()
            .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position,
                playing ? 1 : 0, since)
            .setActions(ACTIONS)
            .build());
    }

    /** With so many spots that no good JPEG of it is small, as of a photograph. They are large enough to stay. */
    private Bitmap cover() {
        int[] pixels = new int[EDGE * EDGE];
        for (int i = 0; i < pixels.length; i++) {
            int spot = ((i / EDGE / SPOT * 7919 + i % EDGE / SPOT) * 40503 >> 7) & 63;
            pixels[i] = Color.HSVToColor(
                new float[] {(song * 120 + i % EDGE * 90f / EDGE + spot) % 360, 0.8f, 0.4f + spot / 105f});
        }
        return Bitmap.createBitmap(pixels, EDGE, EDGE, Bitmap.Config.ARGB_8888);
    }
}
