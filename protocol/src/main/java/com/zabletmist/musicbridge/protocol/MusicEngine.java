package com.zabletmist.musicbridge.protocol;

import com.google.gson.JsonObject;

/**
 * Motor musical del receptor. {@link ReceiverSession} valida los mensajes y delega aquí; la
 * implementación real (MediaPlayer + MediaStore) vive en la app. Los fallos se señalan con
 * {@link ProtocolException} y un código de {@link ErrorCodes}.
 */
public interface MusicEngine {
    /**
     * Reproduce. Con {@code trackId} empieza esa pista; sin él reanuda la actual o empieza por la
     * primera. Si {@code snapshot} no es null y no coincide con la biblioteca actual: STALE_LIBRARY.
     */
    void play(Long trackId, Integer snapshot) throws ProtocolException;

    void pause() throws ProtocolException;

    void togglePlayback() throws ProtocolException;

    void next() throws ProtocolException;

    void previous() throws ProtocolException;

    /** Devuelve la posición aplicada (acotada a la duración). NOTHING_LOADED si no hay pista. */
    int seek(int positionMs) throws ProtocolException;

    /** Fija el volumen de música (pasos del sistema); devuelve {"level":..., "max":...}. */
    JsonObject setVolume(int level) throws ProtocolException;

    /** Página de la biblioteca (GET_LIBRARY). */
    JsonObject library(LibraryQuery query) throws ProtocolException;

    /** Añade al estado: playing, position_ms, duration_ms, track_*, volumen, salida de audio. */
    void fillStatus(JsonObject status);
}
