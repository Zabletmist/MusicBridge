package com.zabletmist.musicbridge.protocol;

import com.google.gson.JsonObject;

/** Una pista de la biblioteca. La ruta es solo local: nunca se envía por Bluetooth. */
public final class TrackInfo {
    private final long id;
    private final String title;
    private final String artist;
    private final int durationMs;
    private final String path;

    public TrackInfo(long id, String title, String artist, int durationMs, String path) {
        this.id = id;
        this.title = title == null ? "" : title;
        this.artist = artist == null ? "" : artist;
        this.durationMs = durationMs;
        this.path = path;
    }

    public long getId() { return id; }
    public String getTitle() { return title; }
    public String getArtist() { return artist; }
    public int getDurationMs() { return durationMs; }
    public String getPath() { return path; }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("id", Long.valueOf(id));
        o.addProperty("title", title);
        o.addProperty("artist", artist);
        o.addProperty("duration_ms", Integer.valueOf(durationMs));
        return o;
    }
}
