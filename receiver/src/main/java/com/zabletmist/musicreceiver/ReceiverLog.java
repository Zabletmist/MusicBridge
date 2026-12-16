package com.zabletmist.musicreceiver;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Registro en memoria (últimas 200 líneas). Nunca registra secretos ni códigos. */
final class ReceiverLog {
    private static final ArrayList<String> LINES = new ArrayList<String>();

    private ReceiverLog() {}

    static synchronized void add(String message) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + message;
        LINES.add(line);
        if (LINES.size() > 200) {
            LINES.remove(0);
        }
        Log.i("MBReceiver", message);
    }

    static synchronized String snapshot() {
        StringBuilder sb = new StringBuilder();
        for (int i = LINES.size() - 1; i >= 0; i--) {   // lo más reciente arriba
            sb.append(LINES.get(i)).append('\n');
        }
        return sb.toString();
    }
}
