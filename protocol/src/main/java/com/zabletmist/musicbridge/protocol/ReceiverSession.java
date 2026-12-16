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

        /** Campos propios del estado del servicio (se añaden a los de la sesión). */
        JsonObject status();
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
        if (MessageTypes.isKnown(type)) {
            return Message.error(req.getRequestId(), ErrorCodes.NOT_IMPLEMENTED,
                    "Aún no implementado: " + type);
        }
        return Message.error(req.getRequestId(), ErrorCodes.UNKNOWN_TYPE, "Tipo desconocido: " + type);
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

    private static String stringOrNull(JsonElement e) {
        return JsonFields.asString(e);
    }
}
