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
}
