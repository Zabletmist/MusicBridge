package com.zabletmist.musicbridge.protocol;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;

/**
 * Serialización y validación de {@link Message} como JSON UTF-8.
 *
 * <p>Nota: no usa StandardCharsets (requiere API 19) ni try-with-resources.
 * Gson analiza en modo permisivo (acepta, p. ej., comillas simples); la validez del
 * mensaje se garantiza con la validación de campos de este codec.
 */
public final class JsonCodec {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private JsonCodec() {}

    public static String encode(Message message) {
        JsonObject o = new JsonObject();
        o.addProperty("protocol_version", Integer.valueOf(message.getProtocolVersion()));
        o.addProperty("request_id", message.getRequestId());
        o.addProperty("type", message.getType());
        o.add("payload", message.getPayload());
        return o.toString();
    }

    public static byte[] encodeToBytes(Message message) {
        return encode(message).getBytes(UTF8);
    }

    /** Decodifica bytes exigiendo UTF-8 válido. */
    public static Message decode(byte[] bytes) throws ProtocolException {
        CharsetDecoder decoder = UTF8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        String json;
        try {
            json = decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new ProtocolException(ErrorCodes.INVALID_UTF8, "El mensaje no es UTF-8 válido", e);
        }
        return decode(json);
    }

    public static Message decode(String json) throws ProtocolException {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            throw new ProtocolException(ErrorCodes.MALFORMED_JSON, "JSON inválido", e);
        } catch (StackOverflowError e) {
            throw new ProtocolException(ErrorCodes.MALFORMED_JSON, "JSON demasiado anidado");
        }
        if (root == null || !root.isJsonObject()) {
            throw new ProtocolException(ErrorCodes.MALFORMED_JSON, "El mensaje debe ser un objeto JSON");
        }
        JsonObject o = root.getAsJsonObject();

        JsonElement versionEl = require(o, "protocol_version");
        Integer version = JsonFields.asInteger(versionEl);
        if (version == null) {
            throw new ProtocolException(ErrorCodes.INVALID_FIELD, "protocol_version debe ser un entero");
        }
        if (version.intValue() != ProtocolConstants.PROTOCOL_VERSION) {
            throw new ProtocolException(ErrorCodes.UNSUPPORTED_VERSION,
                    "Versión de protocolo no soportada: " + version);
        }

        String requestId = JsonFields.asString(require(o, "request_id"));
        String type = JsonFields.asString(require(o, "type"));
        if (requestId == null || type == null) {
            throw new ProtocolException(ErrorCodes.INVALID_FIELD, "request_id y type deben ser cadenas");
        }
        String problem = Message.validateFields(requestId, type);
        if (problem != null) {
            throw new ProtocolException(ErrorCodes.INVALID_FIELD, problem);
        }

        JsonElement payloadEl = require(o, "payload");
        if (!payloadEl.isJsonObject()) {
            throw new ProtocolException(ErrorCodes.INVALID_FIELD, "payload debe ser un objeto");
        }
        return new Message(version.intValue(), requestId, type, payloadEl.getAsJsonObject());
    }

    private static JsonElement require(JsonObject o, String name) throws ProtocolException {
        JsonElement e = o.get(name);
        if (e == null || e.isJsonNull()) {
            throw new ProtocolException(ErrorCodes.MISSING_FIELD, "Falta el campo " + name);
        }
        return e;
    }
}
