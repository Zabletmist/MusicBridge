package com.zabletmist.musicbridge.protocol;

/** Constantes compartidas por receptor (B) y controlador (A). Fuente única de verdad. */
public final class ProtocolConstants {
    private ProtocolConstants() {}

    public static final int PROTOCOL_VERSION = 1;

    /** Nombre del registro SDP del servicio. */
    public static final String SERVICE_NAME = "MusicBridge";

    /** UUID fijo del servicio RFCOMM (generado al azar para MusicBridge). */
    public static final String SERVICE_UUID = "748559c1-74a5-4836-a383-7186873e6025";

    /** Bytes del prefijo de longitud (big-endian). */
    public static final int HEADER_BYTES = 4;

    /**
     * Máximo del cuerpo JSON en bytes. Valor conservador inicial; pendiente de
     * validar en ambos dispositivos (ver README).
     */
    public static final int MAX_MESSAGE_BYTES = 64 * 1024;

    public static final int MAX_REQUEST_ID_LENGTH = 64;

    public static final int DEFAULT_PAGE_LIMIT = 50;
    public static final int MAX_PAGE_LIMIT = 50;
    public static final int MAX_CURSOR_LENGTH = 128;

    // --- Autorización (Etapa 2) ---

    /** Duración de la ventana de autorización (primera vez o cambio de teléfono). */
    public static final long AUTH_WINDOW_MS = 5L * 60L * 1000L;

    /** Intentos de código fallidos permitidos dentro de una ventana antes de cerrarla. */
    public static final int AUTH_MAX_CODE_ATTEMPTS = 5;

    /** Longitud del código de un solo uso (solo dígitos) para cambiar de teléfono. */
    public static final int AUTH_CODE_LENGTH = 8;

    /** Longitud admitida del secreto que genera el controlador (caracteres A-Z a-z 0-9 _ -). */
    public static final int AUTH_SECRET_MIN_LENGTH = 16;
    public static final int AUTH_SECRET_MAX_LENGTH = 128;

    /** Tiempo máximo para autenticarse tras conectar; el receptor cierra el socket si se agota. */
    public static final long AUTH_TIMEOUT_MS = 15000L;

    /** AUTH rechazados en una misma sesión antes de cerrarla. */
    public static final int MAX_AUTH_FAILURES_PER_SESSION = 3;

    /** Mensajes inválidos seguidos (con el framing intacto) antes de cerrar la sesión. */
    public static final int MAX_CONSECUTIVE_BAD_MESSAGES = 5;
}
