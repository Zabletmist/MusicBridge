package com.zabletmist.musicbridge.protocol;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/** Payload de GET_LIBRARY: {"cursor": null|string, "limit": int}. El límite se acota al máximo. */
public final class LibraryQuery {
    private final String cursor;
    private final int limit;

    public LibraryQuery(String cursor, int limit) {
        this.cursor = cursor;
        this.limit = limit;
    }

    /** Cursor opaco de la página anterior, o null para la primera página. */
    public String getCursor() { return cursor; }
    public int getLimit() { return limit; }

    public static LibraryQuery fromPayload(JsonObject payload) throws ProtocolException {
        String cursor = null;
        JsonElement c = payload.get("cursor");
        if (c != null && !c.isJsonNull()) {
            cursor = JsonFields.asString(c);
            if (cursor == null || cursor.length() == 0
                    || cursor.length() > ProtocolConstants.MAX_CURSOR_LENGTH) {
                throw new ProtocolException(ErrorCodes.INVALID_FIELD, "cursor inválido");
            }
        }
        int limit = ProtocolConstants.DEFAULT_PAGE_LIMIT;
        JsonElement l = payload.get("limit");
        if (l != null && !l.isJsonNull()) {
            Integer parsed = JsonFields.asInteger(l);
            if (parsed == null || parsed.intValue() < 1) {
                throw new ProtocolException(ErrorCodes.INVALID_FIELD, "limit debe ser un entero >= 1");
            }
            limit = Math.min(parsed.intValue(), ProtocolConstants.MAX_PAGE_LIMIT);
        }
        return new LibraryQuery(cursor, limit);
    }

    public JsonObject toPayload() {
        JsonObject o = new JsonObject();
        if (cursor == null) {
            o.add("cursor", JsonNull.INSTANCE);
        } else {
            o.addProperty("cursor", cursor);
        }
        o.addProperty("limit", Integer.valueOf(limit));
        return o;
    }
}
