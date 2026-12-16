package com.zabletmist.musicbridge.protocol;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Lógica de una sesión del receptor (B), sin Android: decide qué responder a cada petición y
 * cuándo hay que cerrar. Los datos propios del teléfono (modelo, estado) los aporta el {@link Host}.
 *
 * <p>Regla de seguridad: antes de autenticarse solo se acepta HELLO y AUTH. Cualquier otra
 * petición recibe ERROR/NOT_AUTHORIZED.
 *
 * <p>Una instancia por conexión; no es segura entre hilos (la usa el hilo de la sesión).
 */
public final class ReceiverSession {

    /** Datos que solo conoce la capa Android. */
    public interface Host {
        String appVersion();

        /** Respuesta de GET_DEVICE_INFO (modelo, Android, ABI...). */
        JsonObject deviceInfo();

        /** Campos propios del estado del servicio (batería, wake lock...). */
        JsonObject status();

        /** Motor musical. */
        MusicEngine music();
    }

    private final AuthPolicy auth;
    private final Host host;
    private final String remoteMac;
    private final boolean bonded;
    private final WallClock clock;

    private volatile boolean authenticated = false;
    private int authGeneration = -1;
    private int authFailures = 0;
    private int badMessages = 0;
    private boolean closeRequested = false;

    /** Reloj de pared para server_time_ms (inyectable para pruebas). */
    public interface WallClock {
        long wallTimeMs();
    }

    public ReceiverSession(AuthPolicy auth, Host host, String remoteMac, boolean bonded, WallClock clock) {
        this.auth = auth;
        this.host = host;
        this.remoteMac = remoteMac;
        this.bonded = bonded;
        this.clock = clock;
    }

    public boolean isAuthenticated() {
        return authenticated;
    }

    /** true cuando la capa de transporte debe cerrar el socket tras enviar la respuesta. */
    public boolean isCloseRequested() {
        return closeRequested;
    }

    /**
     * Se llama cuando llega algo ilegible con el framing intacto (JSON malformado, campo
     * inválido...). Devuelve el ERROR a enviar con request_id "-".
     */
    public Message onBadMessage(ProtocolException e) {
        badMessages++;
        if (badMessages >= ProtocolConstants.MAX_CONSECUTIVE_BAD_MESSAGES) {
            closeRequested = true;
        }
        return Message.error(Message.UNKNOWN_REQUEST_ID, e.getCode(), e.getMessage());
    }

    public Message handle(Message req) {
        badMessages = 0;
        String type = req.getType();

        // Si se autorizó a otro dispositivo o se restableció, esta sesión ya no vale.
        if (authenticated && authGeneration != auth.generation()) {
            authenticated = false;
            closeRequested = true;
            return Message.error(req.getRequestId(), ErrorCodes.NOT_AUTHORIZED, "Autorización revocada");
        }

        if (MessageTypes.HELLO.equals(type)) {
            return hello(req);
        }
        if (MessageTypes.AUTH.equals(type)) {
            return authenticate(req);
        }
        if (!authenticated) {
            return Message.error(req.getRequestId(), ErrorCodes.NOT_AUTHORIZED, "Autentícate primero");
        }

        if (MessageTypes.PING.equals(type)) {
            JsonObject p = new JsonObject();
            p.addProperty("server_time_ms", Long.valueOf(clock.wallTimeMs()));
            return Message.success(req, p);
        }
        if (MessageTypes.GET_DEVICE_INFO.equals(type)) {
            return Message.success(req, host.deviceInfo());
        }
        if (MessageTypes.GET_STATUS.equals(type)) {
            JsonObject p = host.status();
            host.music().fillStatus(p);
            p.addProperty("enrolled", Boolean.valueOf(auth.isEnrolled()));
            p.addProperty("auth_window_open", Boolean.valueOf(auth.isWindowOpen()));
            return Message.success(req, p);
        }
        if (MessageTypes.OPEN_AUTH_WINDOW.equals(type)) {
            return openAuthWindow(req);
        }
        if (MessageTypes.DISCONNECT.equals(type)) {
            closeRequested = true;
            return Message.success(req, new JsonObject());
        }
        if (isMusicCommand(type)) {
            try {
                return music(req);
            } catch (ProtocolException e) {
                return Message.error(req.getRequestId(), e.getCode(), e.getMessage());
            }
        }
        return Message.error(req.getRequestId(), ErrorCodes.UNKNOWN_TYPE, "Tipo desconocido o no válido como petición: " + type);
    }

    private Message hello(Message req) {
        JsonObject p = new JsonObject();
        p.addProperty("server", "receiver");
        p.addProperty("protocol_version", Integer.valueOf(ProtocolConstants.PROTOCOL_VERSION));
        p.addProperty("app_version", host.appVersion());
        p.addProperty("authenticated", Boolean.valueOf(authenticated));
        p.addProperty("enrolled", Boolean.valueOf(auth.isEnrolled()));
        p.addProperty("auth_window_open", Boolean.valueOf(auth.isWindowOpen()));
        return Message.success(req, p);
    }

    private Message authenticate(Message req) {
        JsonObject in = req.getPayload();
        String secret = stringOrNull(in.get("secret"));
        JsonElement codeEl = in.get("code");
        String code = stringOrNull(codeEl);
        if (codeEl != null && !codeEl.isJsonNull() && code == null) {
            return Message.error(req.getRequestId(), ErrorCodes.INVALID_FIELD, "code debe ser una cadena");
        }
        if (secret == null) {
            return Message.error(req.getRequestId(), ErrorCodes.MISSING_FIELD, "Falta secret");
        }

        AuthPolicy.Result r = auth.authenticate(remoteMac, bonded, secret, code);
        JsonObject p = new JsonObject();
        switch (r) {
            case AUTHENTICATED:
            case ENROLLED:
                authenticated = true;
                authFailures = 0;
                authGeneration = auth.generation();
                p.addProperty("ok", Boolean.TRUE);
                p.addProperty("mode", r == AuthPolicy.Result.ENROLLED ? "enrolled" : "authenticated");
                return Message.success(req, p);
            case INVALID:
                return Message.error(req.getRequestId(), ErrorCodes.INVALID_FIELD,
                        "secret o code con formato inválido");
            default:
                authenticated = false;
                authFailures++;
                if (authFailures >= ProtocolConstants.MAX_AUTH_FAILURES_PER_SESSION) {
                    closeRequested = true;
                }
                return Message.error(req.getRequestId(), ErrorCodes.NOT_AUTHORIZED, "Autorización rechazada");
        }
    }

    private Message openAuthWindow(Message req) {
        String code = stringOrNull(req.getPayload().get("code"));
        if (code == null) {
            return Message.error(req.getRequestId(), ErrorCodes.MISSING_FIELD, "Falta code");
        }
        if (!auth.openCodeWindow(code)) {
            return Message.error(req.getRequestId(), ErrorCodes.INVALID_FIELD,
                    "code debe tener " + ProtocolConstants.AUTH_CODE_LENGTH + " dígitos");
        }
        JsonObject p = new JsonObject();
        p.addProperty("expires_in_ms", Long.valueOf(auth.windowRemainingMs()));
        return Message.success(req, p);
    }

    private static boolean isMusicCommand(String type) {
        return MessageTypes.GET_LIBRARY.equals(type) || MessageTypes.PLAY.equals(type)
                || MessageTypes.PAUSE.equals(type) || MessageTypes.TOGGLE_PLAYBACK.equals(type)
                || MessageTypes.NEXT.equals(type) || MessageTypes.PREVIOUS.equals(type)
                || MessageTypes.SEEK.equals(type) || MessageTypes.SET_VOLUME.equals(type);
    }

    private Message music(Message req) throws ProtocolException {
        String type = req.getType();
        JsonObject in = req.getPayload();
        MusicEngine m = host.music();

        if (MessageTypes.GET_LIBRARY.equals(type)) {
            return Message.success(req, m.library(LibraryQuery.fromPayload(in)));
        }
        if (MessageTypes.PLAY.equals(type)) {
            Long trackId = null;
            JsonElement t = in.get("track_id");
            if (t != null && !t.isJsonNull()) {
                trackId = JsonFields.asLong(t);
                if (trackId == null || trackId.longValue() < 0) {
                    throw new ProtocolException(ErrorCodes.INVALID_FIELD, "track_id debe ser un entero >= 0");
                }
            }
            Integer snapshot = null;
            JsonElement sn = in.get("snapshot");
            if (sn != null && !sn.isJsonNull()) {
                snapshot = JsonFields.asInteger(sn);
                if (snapshot == null) {
                    throw new ProtocolException(ErrorCodes.INVALID_FIELD, "snapshot debe ser un entero");
                }
            }
            m.play(trackId, snapshot);
            return Message.success(req, new JsonObject());
        }
        if (MessageTypes.PAUSE.equals(type)) {
            m.pause();
            return Message.success(req, new JsonObject());
        }
        if (MessageTypes.TOGGLE_PLAYBACK.equals(type)) {
            m.togglePlayback();
            return Message.success(req, new JsonObject());
        }
        if (MessageTypes.NEXT.equals(type)) {
            m.next();
            return Message.success(req, new JsonObject());
        }
        if (MessageTypes.PREVIOUS.equals(type)) {
            m.previous();
            return Message.success(req, new JsonObject());
        }
        if (MessageTypes.SEEK.equals(type)) {
            int pos = requireNonNegativeInt(in, "position_ms");
            JsonObject p = new JsonObject();
            p.addProperty("position_ms", Integer.valueOf(m.seek(pos)));
            return Message.success(req, p);
        }
        // SET_VOLUME
        int level = requireNonNegativeInt(in, "level");
        return Message.success(req, m.setVolume(level));
    }

    private static int requireNonNegativeInt(JsonObject in, String field) throws ProtocolException {
        JsonElement e = in.get(field);
        if (e == null || e.isJsonNull()) {
            throw new ProtocolException(ErrorCodes.MISSING_FIELD, "Falta " + field);
        }
        Integer v = JsonFields.asInteger(e);
        if (v == null || v.intValue() < 0) {
            throw new ProtocolException(ErrorCodes.INVALID_FIELD, field + " debe ser un entero >= 0");
        }
        return v.intValue();
    }

    private static String stringOrNull(JsonElement e) {
        return JsonFields.asString(e);
    }
}
