package com.zabletmist.musicbridge.protocol;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** Lectura estricta de campos JSON. Gson convierte números fraccionarios a int en silencio; aquí no. */
final class JsonFields {
    private JsonFields() {}

    /** Entero JSON o null si no es un número entero representable en int. */
    static Integer asInteger(JsonElement e) {
        if (e == null || !e.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive p = e.getAsJsonPrimitive();
        if (!p.isNumber()) {
            return null;
        }
        try {
            return Integer.valueOf(p.getAsString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** Entero JSON (long) o null si no es un número entero representable en long. */
    static Long asLong(JsonElement e) {
        if (e == null || !e.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive p = e.getAsJsonPrimitive();
        if (!p.isNumber()) {
            return null;
        }
        try {
            return Long.valueOf(p.getAsString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** Cadena JSON o null si no es una cadena (un número no cuenta). */
    static String asString(JsonElement e) {
        if (e == null || !e.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive p = e.getAsJsonPrimitive();
        return p.isString() ? p.getAsString() : null;
    }
}
