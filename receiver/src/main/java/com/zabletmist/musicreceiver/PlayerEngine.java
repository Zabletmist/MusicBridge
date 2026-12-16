package com.zabletmist.musicreceiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.PowerManager;
import android.provider.MediaStore;

import com.google.gson.JsonObject;
import com.zabletmist.musicbridge.protocol.ErrorCodes;
import com.zabletmist.musicbridge.protocol.LibraryQuery;
import com.zabletmist.musicbridge.protocol.MusicEngine;
import com.zabletmist.musicbridge.protocol.Playlist;
import com.zabletmist.musicbridge.protocol.ProtocolException;
import com.zabletmist.musicbridge.protocol.TrackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Motor musical de B: MediaStore + MediaPlayer + foco de audio. Todas las operaciones públicas
 * están sincronizadas (las llaman los hilos de sesión y los callbacks del sistema).
 *
 * <p>La lógica de orden, siguiente/anterior y paginación vive en {@link Playlist} (probada en CI).
 */
final class PlayerEngine implements MusicEngine, AudioManager.OnAudioFocusChangeListener {

    interface Listener {
        void onChanged();
    }

    /** Se excluyen tonos, notas de voz y similares. */
    private static final int MIN_DURATION_MS = 30000;

    private final Context ctx;
    private final AudioManager am;
    private final Playlist playlist = new Playlist();
    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // Se desconectaron los auriculares: pausar en vez de sonar por el altavoz de golpe.
            pause();
        }
    };

    private Listener listener;
    private MediaPlayer mp;
    private boolean prepared = false;
    private boolean hasFocus = false;
    private boolean pausedByFocus = false;
    private boolean ducked = false;
    private int consecutiveErrors = 0;
    private TrackInfo nowPlaying;   // pista cargada (puede haber salido ya de la biblioteca)
    private boolean released = false;

    PlayerEngine(Context context) {
        this.ctx = context.getApplicationContext();
        this.am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        ctx.registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        refreshLibrary();
    }

    synchronized void setListener(Listener l) {
        listener = l;
    }

    /** Título de la pista cargada o null; y si está sonando. Para la notificación. */
    synchronized String nowTitle() {
        return nowPlaying == null ? null : nowPlaying.getTitle();
    }

    synchronized boolean isPlayingNow() {
        return mp != null && prepared && mp.isPlaying();
    }

    synchronized void release() {
        released = true;
        try {
            ctx.unregisterReceiver(noisyReceiver);
        } catch (RuntimeException ignored) {
        }
        releasePlayer();
        abandonFocus();
    }

    // --- MusicEngine ---

    @Override
    public synchronized void play(Long trackId, Integer snapshot) throws ProtocolException {
        if (snapshot != null && snapshot.intValue() != playlist.snapshot()) {
            throw new ProtocolException(ErrorCodes.STALE_LIBRARY, "La biblioteca cambió; pídela de nuevo");
        }
        consecutiveErrors = 0;
        ensureTracks();
        if (trackId != null) {
            if (!playlist.select(trackId.longValue())) {
                throw new ProtocolException(ErrorCodes.TRACK_NOT_FOUND, "Pista inexistente: " + trackId);
            }
            startTrack(playlist.current());
            return;
        }
        if (mp != null && prepared) {
            resume();
            return;
        }
        TrackInfo c = playlist.current();
        if (c == null) {
            c = playlist.selectFirst();
        }
        startTrack(c);
    }

    @Override
    public synchronized void pause() {
        if (mp != null && prepared && mp.isPlaying()) {
            mp.pause();
        }
        pausedByFocus = false;
        abandonFocus();
        changed();
    }

    @Override
    public synchronized void togglePlayback() throws ProtocolException {
        if (isPlayingNow()) {
            pause();
        } else {
            play(null, null);
        }
    }

    @Override
    public synchronized void next() throws ProtocolException {
        consecutiveErrors = 0;
        ensureTracks();
        startTrack(playlist.advance());
    }

    @Override
    public synchronized void previous() throws ProtocolException {
        consecutiveErrors = 0;
        ensureTracks();
        if (mp != null && prepared && Playlist.shouldRestartOnPrevious(mp.getCurrentPosition())) {
            mp.seekTo(0);
            changed();
            return;
        }
        startTrack(playlist.retreat());
    }

    @Override
    public synchronized int seek(int positionMs) throws ProtocolException {
        if (mp == null || !prepared) {
            throw new ProtocolException(ErrorCodes.NOTHING_LOADED, "No hay ninguna pista cargada");
        }
        int target = Math.max(0, Math.min(positionMs, mp.getDuration()));
        mp.seekTo(target);
        return target;
    }

    @Override
    public synchronized JsonObject setVolume(int level) {
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.min(level, max), 0);
        JsonObject o = new JsonObject();
        o.addProperty("level", Integer.valueOf(am.getStreamVolume(AudioManager.STREAM_MUSIC)));
        o.addProperty("max", Integer.valueOf(max));
        return o;
    }

    @Override
    public synchronized JsonObject library(LibraryQuery query) throws ProtocolException {
        if (query.getCursor() == null) {
            refreshLibrary();   // primera página = foto nueva de la biblioteca
        }
        return playlist.page(query);
    }

    @Override
    public synchronized void fillStatus(JsonObject p) {
        boolean live = mp != null && prepared;
        p.addProperty("playing", Boolean.valueOf(live && mp.isPlaying()));
        p.addProperty("position_ms", Integer.valueOf(live ? mp.getCurrentPosition() : 0));
        p.addProperty("duration_ms", Integer.valueOf(live ? mp.getDuration() : 0));
        p.addProperty("track_count", Integer.valueOf(playlist.size()));
        p.addProperty("snapshot", Integer.valueOf(playlist.snapshot()));
        if (nowPlaying != null) {
            p.addProperty("track_id", Long.valueOf(nowPlaying.getId()));
            p.addProperty("title", nowPlaying.getTitle());
            p.addProperty("artist", nowPlaying.getArtist());
        }
        p.addProperty("music_volume", Integer.valueOf(am.getStreamVolume(AudioManager.STREAM_MUSIC)));
        p.addProperty("music_volume_max", Integer.valueOf(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)));
        p.addProperty("a2dp_on", Boolean.valueOf(am.isBluetoothA2dpOn()));
        p.addProperty("wired_headset_on", Boolean.valueOf(am.isWiredHeadsetOn()));
    }

    // --- foco de audio ---

    @Override
    public synchronized void onAudioFocusChange(int change) {
        if (mp == null || !prepared || released) {
            return;
        }
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                if (mp.isPlaying()) {
                    mp.pause();
                }
                pausedByFocus = false;
                hasFocus = false;   // el sistema ya nos lo quitó
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (mp.isPlaying()) {
                    mp.pause();
                    pausedByFocus = true;
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                mp.setVolume(0.2f, 0.2f);
                ducked = true;
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (ducked) {
                    mp.setVolume(1f, 1f);
                    ducked = false;
                }
                if (pausedByFocus) {
                    mp.start();
                    pausedByFocus = false;
                }
                break;
            default:
                break;
        }
        changed();
    }

    // --- internos (siempre con el bloqueo tomado) ---

    private void ensureTracks() throws ProtocolException {
        if (playlist.size() == 0) {
            refreshLibrary();
        }
        if (playlist.size() == 0) {
            throw new ProtocolException(ErrorCodes.NO_TRACKS, "No hay música en el teléfono");
        }
    }

    private void refreshLibrary() {
        List<TrackInfo> list = new ArrayList<TrackInfo>();
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    new String[] {
                            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
                            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION,
                            MediaStore.Audio.Media.DATA },
                    MediaStore.Audio.Media.IS_MUSIC + " != 0 AND "
                            + MediaStore.Audio.Media.DURATION + " >= " + MIN_DURATION_MS,
                    null, null);
            while (c != null && c.moveToNext()) {
                String path = c.getString(4);
                if (path == null) {
                    continue;
                }
                list.add(new TrackInfo(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), path));
            }
        } catch (RuntimeException e) {
            ReceiverLog.add("Error leyendo MediaStore: " + e);
        } finally {
            if (c != null) {
                c.close();
            }
        }
        playlist.replace(list);
        ReceiverLog.add("Biblioteca: " + list.size() + " canciones");
    }

    private void startTrack(TrackInfo t) throws ProtocolException {
        if (t == null) {
            throw new ProtocolException(ErrorCodes.NO_TRACKS, "No hay música en el teléfono");
        }
        releasePlayer();
        final MediaPlayer p = new MediaPlayer();
        try {
            p.setDataSource(t.getPath());
            p.setAudioStreamType(AudioManager.STREAM_MUSIC);
            // Mantiene la CPU despierta mientras suena (con la pantalla apagada).
            p.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK);
            p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer m) {
                    onTrackCompleted(m);
                }
            });
            p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    onPlayerError(m, what, extra);
                    return true;
                }
            });
            p.prepare();
        } catch (Exception e) {
            p.release();
            ReceiverLog.add("No se pudo abrir la pista " + t.getId() + ": " + e);
            throw new ProtocolException(ErrorCodes.PLAYBACK_ERROR, "No se pudo abrir la pista");
        }
        mp = p;
        prepared = true;
        nowPlaying = t;
        ducked = false;
        pausedByFocus = false;
        try {
            requestFocusOrThrow();
        } catch (ProtocolException e) {
            // La pista queda cargada y en pausa; PLAY podrá reintentarlo.
            changed();
            throw e;
        }
        p.start();
        changed();
    }

    private void resume() throws ProtocolException {
        requestFocusOrThrow();
        if (ducked) {
            mp.setVolume(1f, 1f);
            ducked = false;
        }
        mp.start();
        pausedByFocus = false;
        changed();
    }

    private void requestFocusOrThrow() throws ProtocolException {
        if (hasFocus) {
            return;
        }
        int r = am.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        if (r != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            throw new ProtocolException(ErrorCodes.PLAYBACK_ERROR, "El sistema no concede el audio ahora");
        }
        hasFocus = true;
    }

    private void abandonFocus() {
        if (hasFocus) {
            am.abandonAudioFocus(this);
            hasFocus = false;
        }
    }

    private void releasePlayer() {
        if (mp != null) {
            try {
                mp.setOnCompletionListener(null);
                mp.setOnErrorListener(null);
                mp.release();
            } catch (RuntimeException ignored) {
            }
            mp = null;
            prepared = false;
        }
    }

    private synchronized void onTrackCompleted(MediaPlayer m) {
        if (m != mp || released) {
            return;   // evento de un reproductor ya sustituido
        }
        consecutiveErrors = 0;
        advanceAfterEnd();
    }

    private synchronized void onPlayerError(MediaPlayer m, int what, int extra) {
        if (m != mp || released) {
            return;
        }
        consecutiveErrors++;
        ReceiverLog.add("Error del reproductor (" + what + "," + extra + ")");
        if (consecutiveErrors > Math.max(1, playlist.size())) {
            ReceiverLog.add("Demasiados errores seguidos: me detengo");
            releasePlayer();
            abandonFocus();
            changed();
            return;
        }
        advanceAfterEnd();
    }

    private void advanceAfterEnd() {
        try {
            startTrack(playlist.advance());
        } catch (ProtocolException e) {
            ReceiverLog.add("No se pudo pasar a la siguiente: " + e.getCode());
            releasePlayer();
            abandonFocus();
            changed();
        }
    }

    private void changed() {
        if (listener != null) {
            listener.onChanged();
        }
    }
}
