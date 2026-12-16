package com.zabletmist.musicreceiver;

import android.content.Context;
import android.content.SharedPreferences;

import com.zabletmist.musicbridge.protocol.AuthPolicy;

/** Guarda en SharedPreferences privadas la MAC y el hash del secreto del dispositivo autorizado. */
final class PrefsAuthStore implements AuthPolicy.Store {
    private static final String FILE = "musicbridge_auth";
    private static final String KEY_MAC = "mac";
    private static final String KEY_HASH = "secret_hash";

    private final SharedPreferences prefs;

    PrefsAuthStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    @Override
    public String getMac() {
        return prefs.getString(KEY_MAC, null);
    }

    @Override
    public String getSecretHash() {
        return prefs.getString(KEY_HASH, null);
    }

    @Override
    public void save(String mac, String secretHash) {
        // commit() (síncrono): la autorización debe quedar guardada antes de responder AUTH_RESULT.
        prefs.edit().putString(KEY_MAC, mac).putString(KEY_HASH, secretHash).commit();
    }

    @Override
    public void clear() {
        prefs.edit().remove(KEY_MAC).remove(KEY_HASH).commit();
    }
}
