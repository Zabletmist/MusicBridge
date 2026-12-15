package com.zabletmist.musicbridge.protocol;

import java.io.IOException;

/** Error de protocolo con un código estable de {@link ErrorCodes}. */
public class ProtocolException extends IOException {
    private static final long serialVersionUID = 1L;

    private final String code;

    public ProtocolException(String code, String message) {
        super(message);
        this.code = code;
    }

    public ProtocolException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
