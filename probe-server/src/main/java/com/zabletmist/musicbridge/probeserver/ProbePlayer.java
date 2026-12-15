package com.zabletmist.musicbridge.probeserver;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.PowerManager;
import android.provider.MediaStore;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Reproductor mínimo para la sonda: MediaStore + MediaPlayer. Todas las operaciones están sincronizadas. */
final class ProbePlayer {
    private static final class Track {
        long id;
        String title;
    }

    /** Si es true, los MediaPlayer nuevos usan setWakeMode(PARTIAL_WAKE_LOCK). */
    static volatile boolean useMediaPlayerWakeMode = false;

    private final Context ctx;
    private final List<Track> tracks = new ArrayList<Track>();
    private MediaPlayer player;
    private int index = -1;

    ProbePlayer(Context context) {
        this.ctx = context.getApplicationContext();
    }

    synchronized int reload() {
        tracks.clear();
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    new String[] { MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE },
                    MediaStore.Audio.Media.IS_MUSIC + " != 0", null, MediaStore.Audio.Media.TITLE);
            while (c != null && c.moveToNext()) {
                Track t = new Track();
                t.id = c.getLong(0);
                t.title = c.getString(1);
                tracks.add(t);
            }
        } catch (RuntimeException e) {
            ProbeLog.add("Error leyendo MediaStore: " + e);
        } finally {
            if (c != null) {
                c.close();
            }
        }
        ProbeLog.add("Canciones encontradas: " + tracks.size());
        return tracks.size();
    }

    /** Devuelve null si todo fue bien, o un texto de error. */
    synchronized String play() {
        if (tracks.isEmpty() && reload() == 0) {
            return "NO_TRACKS";
        }
        try {
            if (player == null) {
                if (index < 0 || index >= tracks.size()) {
                    index = 0;
                }
                prepareCurrent();
            }
            player.start();
            ProbeLog.add("Reproduciendo: " + tracks.get(index).title);
            return null;
        } catch (Exception e) {
            release();
            return "PLAYBACK_ERROR: " + e;
        }
    }

    synchronized void pause() {
        if (player != null && player.isPlaying()) {
            player.pause();
            ProbeLog.add("Pausado");
        }
    }

    synchronized void release() {
        if (player != null) {
            try {
                player.release();
            } catch (RuntimeException ignored) {
            }
            player = null;
        }
    }

    private void prepareCurrent() throws IOException {
        release();
        Track t = tracks.get(index);
        MediaPlayer mp = new MediaPlayer();
        mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
        if (useMediaPlayerWakeMode) {
            mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK);
        }
        mp.setDataSource(ctx, ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, t.id));
        mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer m) {
                onCompleted();
            }
        });
        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer m, int what, int extra) {
                ProbeLog.add("MediaPlayer error what=" + what + " extra=" + extra);
                synchronized (ProbePlayer.this) {
                    release();
                }
                return true;
            }
        });
        mp.prepare();
        player = mp;
    }

    private synchronized void onCompleted() {
        try {
            index = (index + 1) % tracks.size();
            prepareCurrent();
            player.start();
            ProbeLog.add("Siguiente pista: " + tracks.get(index).title);
        } catch (Exception e) {
            ProbeLog.add("No se pudo pasar a la siguiente pista: " + e);
            release();
        }
    }

    synchronized void fillStatus(JsonObject o) {
        boolean playing = false;
        int pos = 0;
        int dur = 0;
        try {
            if (player != null) {
                playing = player.isPlaying();
                pos = player.getCurrentPosition();
                dur = player.getDuration();
            }
        } catch (RuntimeException ignored) {
        }
        o.addProperty("playing", Boolean.valueOf(playing));
        o.addProperty("position_ms", Integer.valueOf(pos));
        o.addProperty("duration_ms", Integer.valueOf(dur));
        o.addProperty("track_count", Integer.valueOf(tracks.size()));
        o.addProperty("title", (index >= 0 && index < tracks.size()) ? tracks.get(index).title : "");
    }
}
