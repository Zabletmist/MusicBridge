package com.zabletmist.musicbridge.protocol;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Framing de longitud prefijada: [4 bytes longitud big-endian][N bytes JSON UTF-8].
 *
 * <p>Reglas:
 * <ul>
 *   <li>Cualquier {@link ProtocolException} de framing (END_OF_STREAM, TRUNCATED,
 *       INVALID_LENGTH, MESSAGE_TOO_LARGE, INVALID_UTF8) deja el flujo desincronizado:
 *       el llamador debe cerrar la sesión.</li>
 *   <li>Los timeouts no se resuelven aquí: BluetoothSocket no admite setSoTimeout, así
 *       que el llamador debe cerrar el socket desde otro hilo (watchdog) para desbloquear read().</li>
 *   <li>write() no es seguro entre hilos sobre el mismo OutputStream: el llamador sincroniza.</li>
 * </ul>
 */
public final class MessageStreams {
    private MessageStreams() {}

    public static void write(OutputStream out, Message message) throws IOException {
        byte[] body = JsonCodec.encodeToBytes(message);
        if (body.length > ProtocolConstants.MAX_MESSAGE_BYTES) {
            throw new ProtocolException(ErrorCodes.MESSAGE_TOO_LARGE,
                    "Mensaje de " + body.length + " bytes supera el máximo");
        }
        byte[] frame = new byte[ProtocolConstants.HEADER_BYTES + body.length];
        frame[0] = (byte) (body.length >>> 24);
        frame[1] = (byte) (body.length >>> 16);
        frame[2] = (byte) (body.length >>> 8);
        frame[3] = (byte) body.length;
        System.arraycopy(body, 0, frame, ProtocolConstants.HEADER_BYTES, body.length);
        out.write(frame);   // una sola escritura: cabecera y cuerpo juntos
        out.flush();
    }

    public static Message read(InputStream in) throws IOException {
        byte[] header = new byte[ProtocolConstants.HEADER_BYTES];
        int got = readFully(in, header, header.length);
        if (got == 0) {
            throw new ProtocolException(ErrorCodes.END_OF_STREAM, "Conexión cerrada");
        }
        if (got < header.length) {
            throw new ProtocolException(ErrorCodes.TRUNCATED, "Cabecera incompleta");
        }
        int length = ((header[0] & 0xFF) << 24) | ((header[1] & 0xFF) << 16)
                | ((header[2] & 0xFF) << 8) | (header[3] & 0xFF);
        if (length <= 0) {   // incluye valores con el bit alto activo (negativos como int)
            throw new ProtocolException(ErrorCodes.INVALID_LENGTH, "Longitud inválida");
        }
        if (length > ProtocolConstants.MAX_MESSAGE_BYTES) {
            // Se valida ANTES de reservar memoria.
            throw new ProtocolException(ErrorCodes.MESSAGE_TOO_LARGE, "Longitud fuera de rango: " + length);
        }
        byte[] body = new byte[length];
        got = readFully(in, body, length);
        if (got < length) {
            throw new ProtocolException(ErrorCodes.TRUNCATED, "Cuerpo incompleto");
        }
        return JsonCodec.decode(body);
    }

    /** Lee hasta {@code len} bytes; devuelve menos solo si hay EOF. */
    private static int readFully(InputStream in, byte[] buf, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, total, len - total);
            if (n < 0) {
                break;
            }
            total += n;
        }
        return total;
    }
}
