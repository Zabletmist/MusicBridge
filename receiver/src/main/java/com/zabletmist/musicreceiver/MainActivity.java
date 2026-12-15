package com.zabletmist.musicreceiver;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

import com.zabletmist.musicbridge.protocol.ProtocolConstants;

/** Esqueleto de la Etapa 1: solo comprueba que el módulo :protocol está enlazado. */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView tv = new TextView(this);
        tv.setPadding(32, 32, 32, 32);
        tv.setText("MusicBridge Receptor (esqueleto, etapa 1)\nProtocolo v"
                + ProtocolConstants.PROTOCOL_VERSION);
        setContentView(tv);
    }
}
