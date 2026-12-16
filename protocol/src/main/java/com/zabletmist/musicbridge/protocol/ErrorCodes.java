package com.zabletmist.musicbridge.protocol;

/** Códigos de error estables. Se usan en {@link ProtocolException} y en mensajes ERROR. */
public final class ErrorCodes {
    private ErrorCodes() {}

    // Errores de transporte / framing (la sesión debe cerrarse).
    public static final String END_OF_STREAM = "END_OF_STREAM";     // cierre limpio entre mensajes
    public static final String TRUNCATED = "TRUNCATED";             // EOF a mitad de un mensaje
    public static final String INVALID_LENGTH = "INVALID_LENGTH";   // longitud <= 0
    public static final String MESSAGE_TOO_LARGE = "MESSAGE_TOO_LARGE";
    public static final String INVALID_UTF8 = "INVALID_UTF8";

    // Errores de contenido (la sesión puede continuar si el framing sigue sincronizado).
    public static final String MALFORMED_JSON = "MALFORMED_JSON";
    public static final String MISSING_FIELD = "MISSING_FIELD";
    public static final String INVALID_FIELD = "INVALID_FIELD";
    public static final String UNSUPPORTED_VERSION = "UNSUPPORTED_VERSION";
    public static final String UNKNOWN_TYPE = "UNKNOWN_TYPE";

    // Errores de aplicación (los usarán receptor/controlador en etapas posteriores).
    public static final String NOT_AUTHORIZED = "NOT_AUTHORIZED";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    /** Tipo conocido del protocolo, pero esta versión de la app aún no lo implementa. */
    public static final String NOT_IMPLEMENTED = "NOT_IMPLEMENTED";

    // Errores del motor musical (Etapa 3).
    public static final String NO_TRACKS = "NO_TRACKS";                 // la biblioteca está vacía
    public static final String TRACK_NOT_FOUND = "TRACK_NOT_FOUND";     // track_id inexistente
    public static final String STALE_LIBRARY = "STALE_LIBRARY";         // el snapshot ya no coincide
    public static final String NOTHING_LOADED = "NOTHING_LOADED";       // SEEK sin pista cargada
    public static final String PLAYBACK_ERROR = "PLAYBACK_ERROR";       // el reproductor falló

    /** true si el código indica que el flujo quedó desincronizado y hay que cerrar la sesión. */
    public static boolean isFramingError(String code) {
        return END_OF_STREAM.equals(code) || TRUNCATED.equals(code) || INVALID_LENGTH.equals(code)
                || MESSAGE_TOO_LARGE.equals(code) || INVALID_UTF8.equals(code);
    }
}
