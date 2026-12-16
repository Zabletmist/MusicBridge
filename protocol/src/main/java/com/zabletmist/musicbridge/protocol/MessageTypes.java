package com.zabletmist.musicbridge.protocol;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Tipos de mensaje conocidos en la versión 1. Un tipo no listado se decodifica igual y lo rechaza la capa de aplicación. */
public final class MessageTypes {
    private MessageTypes() {}

    // Sesión
    public static final String HELLO = "HELLO";
    public static final String AUTH = "AUTH";
    public static final String AUTH_RESULT = "AUTH_RESULT";
    public static final String PING = "PING";
    public static final String PONG = "PONG";
    public static final String ERROR = "ERROR";
    public static final String DISCONNECT = "DISCONNECT";
    /** Controlador autorizado -> receptor: abre la ventana para autorizar otro teléfono. */
    public static final String OPEN_AUTH_WINDOW = "OPEN_AUTH_WINDOW";

    // Consultas
    public static final String GET_DEVICE_INFO = "GET_DEVICE_INFO";
    public static final String GET_STATUS = "GET_STATUS";
    public static final String GET_LIBRARY = "GET_LIBRARY";

    // Controles
    public static final String PLAY = "PLAY";
    public static final String PAUSE = "PAUSE";
    public static final String TOGGLE_PLAYBACK = "TOGGLE_PLAYBACK";
    public static final String NEXT = "NEXT";
    public static final String PREVIOUS = "PREVIOUS";
    public static final String SEEK = "SEEK";
    public static final String SET_VOLUME = "SET_VOLUME";

    private static final Set<String> KNOWN = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            HELLO, AUTH, AUTH_RESULT, PING, PONG, ERROR, DISCONNECT, OPEN_AUTH_WINDOW,
            GET_DEVICE_INFO, GET_STATUS, GET_LIBRARY,
            PLAY, PAUSE, TOGGLE_PLAYBACK, NEXT, PREVIOUS, SEEK, SET_VOLUME)));

    public static boolean isKnown(String type) {
        return type != null && KNOWN.contains(type);
    }

    /**
     * Tipo de la respuesta correcta a una petición. PING responde PONG y AUTH responde
     * AUTH_RESULT; el resto responde con el mismo tipo que la petición. Un fallo siempre
     * responde ERROR.
     */
    public static String responseTypeFor(String requestType) {
        if (PING.equals(requestType)) {
            return PONG;
        }
        if (AUTH.equals(requestType)) {
            return AUTH_RESULT;
        }
        return requestType;
    }
}
