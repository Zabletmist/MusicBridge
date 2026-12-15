package com.zabletmist.musicbridge.protocol;

import com.google.gson.JsonObject;

import java.util.regex.Pattern;

/** Mensaje de aplicación: protocol_version, request_id, type y payload. Inmutable salvo el contenido del payload. */
public final class Message {
    /** request_id para errores cuando no se pudo leer el de la petición. */
    public static final String UNKNOWN_REQUEST_ID = "-";

    private static final Pattern TYPE_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]{0,31}");

    private final int protocolVersion;
    private final String requestId;
    private final String type;
    private final JsonObject payload;

    public Message(int protocolVersion, String requestId, String type, JsonObject payload) {
        String problem = validateFields(requestId, type);
        if (problem == null && payload == null) {
            problem = "payload nulo";
        }
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
        this.protocolVersion = protocolVersion;
        this.requestId = requestId;
        this.type = type;
        this.payload = payload;
    }

    /** Devuelve null si los campos son válidos o la descripción del problema. */
    static String validateFields(String requestId, String type) {
        if (requestId == null || requestId.length() == 0) {
            return "request_id vacío";
        }
        if (requestId.length() > ProtocolConstants.MAX_REQUEST_ID_LENGTH) {
            return "request_id demasiado largo";
        }
        if (type == null || !TYPE_PATTERN.matcher(type).matches()) {
            return "type inválido";
        }
        return null;
    }

    public static Message request(String requestId, String type, JsonObject payload) {
        return new Message(ProtocolConstants.PROTOCOL_VERSION, requestId, type, payload);
    }

    public static Message request(String requestId, String type) {
        return request(requestId, type, new JsonObject());
    }

    /** Respuesta correcta: mismo request_id, tipo según {@link MessageTypes#responseTypeFor}. */
    public static Message success(Message request, JsonObject payload) {
        return new Message(ProtocolConstants.PROTOCOL_VERSION, request.requestId,
                MessageTypes.responseTypeFor(request.type), payload);
    }

    /** Respuesta de error: type ERROR, payload {"code":..., "message":...}. */
    public static Message error(String requestId, String code, String message) {
        JsonObject payload = new JsonObject();
        payload.addProperty("code", code);
        payload.addProperty("message", message);
        return new Message(ProtocolConstants.PROTOCOL_VERSION, requestId, MessageTypes.ERROR, payload);
    }

    public int getProtocolVersion() { return protocolVersion; }
    public String getRequestId() { return requestId; }
    public String getType() { return type; }
    public JsonObject getPayload() { return payload; }
    public boolean isError() { return MessageTypes.ERROR.equals(type); }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Message)) return false;
        Message m = (Message) o;
        return protocolVersion == m.protocolVersion
                && requestId.equals(m.requestId)
                && type.equals(m.type)
                && payload.equals(m.payload);
    }

    @Override
    public int hashCode() {
        int h = protocolVersion;
        h = 31 * h + requestId.hashCode();
        h = 31 * h + type.hashCode();
        h = 31 * h + payload.hashCode();
        return h;
    }

    @Override
    public String toString() {
        return "Message{v=" + protocolVersion + ", id=" + requestId + ", type=" + type + "}";
    }
}
