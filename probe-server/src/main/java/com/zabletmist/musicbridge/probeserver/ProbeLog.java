package com.zabletmist.musicbridge.probeserver;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Registro en memoria (últimas 300 líneas) visible en la pantalla de la sonda. */
final class ProbeLog {
    interface Listener {
        void onLine(String line);
    }

    private static final ArrayList<String> LINES = new ArrayList<String>();
    private static Listener listener;

    private ProbeLog() {}

    static synchronized void add(String message) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + message;
        LINES.add(line);
        if (LINES.size() > 300) {
            LINES.remove(0);
        }
        Log.i("MBProbe", message);
        if (listener != null) {
            listener.onLine(line);
        }
    }

    static synchronized String snapshot() {
        StringBuilder sb = new StringBuilder();
        for (String l : LINES) {
            sb.append(l).append('\n');
        }
        return sb.toString();
    }

    static synchronized void setListener(Listener l) {
        listener = l;
    }
}
