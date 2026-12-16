package com.zabletmist.musicreceiver;

import android.content.Context;
import android.os.SystemClock;

import com.zabletmist.musicbridge.protocol.AuthPolicy;

/** Punto único de acceso a la política de autorización (la comparten servicio y pantalla). */
final class ReceiverApp {
    private static AuthPolicy auth;

    private ReceiverApp() {}

    static synchronized AuthPolicy auth(Context context) {
        if (auth == null) {
            auth = new AuthPolicy(new PrefsAuthStore(context), new AuthPolicy.Clock() {
                @Override
                public long nowMs() {
                    return SystemClock.elapsedRealtime();
                }
            });
        }
        return auth;
    }
}
