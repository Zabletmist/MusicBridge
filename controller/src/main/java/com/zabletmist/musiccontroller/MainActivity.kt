package com.zabletmist.musiccontroller

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.zabletmist.musicbridge.protocol.ProtocolConstants

/** Esqueleto de la Etapa 1: solo comprueba que el módulo :protocol está enlazado. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tv = TextView(this)
        tv.setPadding(32, 32, 32, 32)
        tv.text = "MusicBridge Mando (esqueleto, etapa 1)\nProtocolo v${ProtocolConstants.PROTOCOL_VERSION}"
        setContentView(tv)
    }
}
