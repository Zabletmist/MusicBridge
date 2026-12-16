package com.zabletmist.musicbridge.protocol;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Lista de reproducción = biblioteca ordenada por id, con una pista actual.
 * Sin dependencias de Android (se prueba en CI). Todos los métodos son sincronizados.
 *
 * <p>El <i>snapshot</i> identifica el contenido de la biblioteca: si cambia (se añadió o se
 * borró música), el controlador debe volver a pedir la lista antes de reproducir por id.
 */
public final class Playlist {
    /** Pulsar "anterior" pasado este punto de la pista reinicia la pista en vez de retroceder. */
    public static final int RESTART_THRESHOLD_MS = 3000;

    private List<TrackInfo> tracks = new ArrayList<TrackInfo>();
    private int snapshot = 0;
    private int index = -1;

    public static boolean shouldRestartOnPrevious(int positionMs) {
        return positionMs > RESTART_THRESHOLD_MS;
    }

    /** Sustituye la biblioteca conservando la pista actual si todavía existe. */
    public synchronized void replace(List<TrackInfo> input) {
        long currentId = index >= 0 ? tracks.get(index).getId() : -1L;
        List<TrackInfo> copy = new ArrayList<TrackInfo>(input);
        Collections.sort(copy, new Comparator<TrackInfo>() {
            @Override
            public int compare(TrackInfo a, TrackInfo b) {
                long x = a.getId();
                long y = b.getId();
                return x < y ? -1 : (x == y ? 0 : 1);
            }
        });
        tracks = copy;
        snapshot = computeSnapshot(copy);
        index = currentId >= 0 ? indexOf(currentId) : -1;
    }

    public synchronized int size() { return tracks.size(); }

    public synchronized int snapshot() { return snapshot; }

    public synchronized TrackInfo current() {
        return index >= 0 ? tracks.get(index) : null;
    }

    public synchronized TrackInfo byId(long id) {
        int i = indexOf(id);
        return i >= 0 ? tracks.get(i) : null;
    }

    /** Selecciona la pista con ese id; false si no existe. */
    public synchronized boolean select(long id) {
        int i = indexOf(id);
        if (i < 0) {
            return false;
        }
        index = i;
        return true;
    }

    /** Selecciona la primera pista; null si no hay ninguna. */
    public synchronized TrackInfo selectFirst() {
        if (tracks.isEmpty()) {
            return null;
        }
        index = 0;
        return tracks.get(0);
    }

    /** Siguiente pista (vuelve al principio al llegar al final); null si no hay pistas. */
    public synchronized TrackInfo advance() {
        if (tracks.isEmpty()) {
            return null;
        }
        index = index < 0 ? 0 : (index + 1) % tracks.size();
        return tracks.get(index);
    }

    /** Pista anterior (salta a la última desde la primera); null si no hay pistas. */
    public synchronized TrackInfo retreat() {
        if (tracks.isEmpty()) {
            return null;
        }
        index = index <= 0 ? tracks.size() - 1 : index - 1;
        return tracks.get(index);
    }

    /** Página de la biblioteca para GET_LIBRARY. El cursor es el id de la última pista enviada. */
    public synchronized JsonObject page(LibraryQuery q) throws ProtocolException {
        long after = -1L;
        if (q.getCursor() != null) {
            try {
                after = Long.parseLong(q.getCursor());
            } catch (NumberFormatException e) {
                throw new ProtocolException(ErrorCodes.INVALID_FIELD, "cursor inválido");
            }
            if (after < 0) {
                throw new ProtocolException(ErrorCodes.INVALID_FIELD, "cursor inválido");
            }
        }
        JsonArray arr = new JsonArray();
        int start = 0;
        while (start < tracks.size() && tracks.get(start).getId() <= after) {
            start++;
        }
        int end = Math.min(tracks.size(), start + q.getLimit());
        for (int i = start; i < end; i++) {
            arr.add(tracks.get(i).toJson());
        }
        JsonObject o = new JsonObject();
        o.addProperty("snapshot", Integer.valueOf(snapshot));
        o.addProperty("total", Integer.valueOf(tracks.size()));
        o.add("tracks", arr);
        if (end < tracks.size()) {
            o.addProperty("next_cursor", String.valueOf(tracks.get(end - 1).getId()));
        } else {
            o.add("next_cursor", JsonNull.INSTANCE);
        }
        return o;
    }

    // --- internos ---

    private int indexOf(long id) {
        for (int i = 0; i < tracks.size(); i++) {
            if (tracks.get(i).getId() == id) {
                return i;
            }
        }
        return -1;
    }

    private static int computeSnapshot(List<TrackInfo> list) {
        int h = 17;
        for (int i = 0; i < list.size(); i++) {
            long id = list.get(i).getId();
            h = 31 * h + (int) (id ^ (id >>> 32));
        }
        return 31 * h + list.size();
    }
}
