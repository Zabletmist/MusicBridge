package com.zabletmist.musicbridge.probecontroller

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.gson.JsonObject
import com.zabletmist.musicbridge.protocol.ErrorCodes
import com.zabletmist.musicbridge.protocol.Message
import com.zabletmist.musicbridge.protocol.MessageStreams
import com.zabletmist.musicbridge.protocol.MessageTypes
import com.zabletmist.musicbridge.protocol.ProtocolConstants
import com.zabletmist.musicbridge.protocol.ProtocolException
import java.io.IOException
import java.io.OutputStream
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * SONDA (Etapa 3): conecta con el receptor, se autentica (AUTH con un secreto guardado en este
 * teléfono) y permite probar cada comando. El secreto se genera al azar la primera vez.
 */
class MainActivity : Activity() {
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var devicesBox: LinearLayout
    private lateinit var codeField: EditText

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var out: OutputStream? = null
    private val sendLock = Any()
    private val counter = AtomicInteger(0)
    private val sentAt = ConcurrentHashMap<String, Long>()
    private val sender = Executors.newSingleThreadExecutor()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val random = SecureRandom()

    // Estado aprendido de las respuestas (para los botones de volumen y "reproducir 1ª").
    @Volatile private var lastVolume = -1
    @Volatile private var lastVolumeMax = 15
    @Volatile private var firstTrackId = -1L
    @Volatile private var snapshot = Int.MIN_VALUE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(16, 16, 16, 16)

        logView = TextView(this)
        logView.textSize = 12f
        scroll = ScrollView(this)
        scroll.addView(logView)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val controls = LinearLayout(this)
        controls.orientation = LinearLayout.VERTICAL

        controls.addView(button("HELLO") { send(MessageTypes.HELLO) })
        controls.addView(button("AUTH (mi secreto)") { sendAuth(null) })
        codeField = EditText(this)
        codeField.hint = "Código de 8 dígitos (cambio de teléfono)"
        codeField.inputType = InputType.TYPE_CLASS_NUMBER
        controls.addView(codeField)
        controls.addView(button("AUTH con el código de arriba") { sendAuth(codeField.text.toString().trim()) })
        controls.addView(button("Abrir ventana: generar código y enviarlo") { openWindow() })
        controls.addView(button("Olvidar mi secreto (simular teléfono nuevo)") { newSecret() })

        controls.addView(button("PING") { send(MessageTypes.PING) })
        controls.addView(button("GET_STATUS") { send(MessageTypes.GET_STATUS) })
        controls.addView(button("GET_DEVICE_INFO") { send(MessageTypes.GET_DEVICE_INFO) })
        controls.addView(button("GET_LIBRARY (1ª página)") { send(MessageTypes.GET_LIBRARY, libraryPayload()) })
        controls.addView(button("PLAY (reanudar / empezar)") { send(MessageTypes.PLAY) })
        controls.addView(button("PLAY 1ª pista de la lista (con snapshot)") { playFirst() })
        controls.addView(button("PAUSE") { send(MessageTypes.PAUSE) })
        controls.addView(button("TOGGLE_PLAYBACK") { send(MessageTypes.TOGGLE_PLAYBACK) })
        controls.addView(button("NEXT") { send(MessageTypes.NEXT) })
        controls.addView(button("PREVIOUS") { send(MessageTypes.PREVIOUS) })
        controls.addView(button("SEEK a 60 s") { send(MessageTypes.SEEK, intPayload("position_ms", 60000)) })
        controls.addView(button("Volumen -") { changeVolume(-1) })
        controls.addView(button("Volumen +") { changeVolume(+1) })
        controls.addView(button("Desconectar (DISCONNECT)") { send(MessageTypes.DISCONNECT) })
        controls.addView(button("Cerrar socket") { closeSocket("Cierre manual") })

        devicesBox = LinearLayout(this)
        devicesBox.orientation = LinearLayout.VERTICAL
        controls.addView(devicesBox)

        val controlsScroll = ScrollView(this)
        controlsScroll.addView(controls)
        root.addView(controlsScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 2f))
        setContentView(root)

        showBondedDevices()
    }

    override fun onDestroy() {
        closeSocket(null)
        sender.shutdownNow()
        super.onDestroy()
    }

    private fun button(label: String, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setOnClickListener { action() }
        return b
    }

    // --- secreto y código ---

    private fun prefs() = getSharedPreferences("probe_controller", Context.MODE_PRIVATE)

    private fun randomText(chars: String, length: Int): String {
        val sb = StringBuilder()
        repeat(length) { sb.append(chars[random.nextInt(chars.length)]) }
        return sb.toString()
    }

    private fun secret(): String {
        var s = prefs().getString("secret", null)
        if (s == null) {
            s = randomText("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789", 32)
            prefs().edit().putString("secret", s).commit()
        }
        return s
    }

    private fun newSecret() {
        prefs().edit().remove("secret").commit()
        secret()
        log("Secreto nuevo generado: este teléfono ahora se presenta como un dispositivo distinto.")
    }

    private fun authPayload(code: String?): JsonObject {
        val p = JsonObject()
        p.addProperty("secret", secret())
        if (!code.isNullOrEmpty()) p.addProperty("code", code)
        return p
    }

    private fun sendAuth(code: String?) {
        send(MessageTypes.AUTH, authPayload(code))
    }

    private fun openWindow() {
        val code = randomText("0123456789", ProtocolConstants.AUTH_CODE_LENGTH)
        val p = JsonObject()
        p.addProperty("code", code)
        runOnUiThread { codeField.setText(code) }
        log("Código generado: $code (válido 5 min en el receptor). Úsalo en el teléfono nuevo.")
        send(MessageTypes.OPEN_AUTH_WINDOW, p)
    }

    // --- cargas útiles ---

    private fun intPayload(field: String, value: Int): JsonObject {
        val p = JsonObject()
        p.addProperty(field, value)
        return p
    }

    private fun libraryPayload(): JsonObject {
        val p = JsonObject()
        p.addProperty("limit", 50)
        return p
    }

    private fun playFirst() {
        if (firstTrackId < 0) {
            log("Primero pulsa GET_LIBRARY para conocer la 1ª pista y el snapshot")
            return
        }
        val p = JsonObject()
        p.addProperty("track_id", firstTrackId)
        p.addProperty("snapshot", snapshot)
        send(MessageTypes.PLAY, p)
    }

    private fun changeVolume(delta: Int) {
        if (lastVolume < 0) {
            log("Volumen desconocido: pulsa GET_STATUS primero")
            return
        }
        val target = (lastVolume + delta).coerceIn(0, lastVolumeMax)
        send(MessageTypes.SET_VOLUME, intPayload("level", target))
    }

    // --- conexión ---

    private fun showBondedDevices() {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) {
            log("Este teléfono no tiene Bluetooth")
            return
        }
        if (!adapter.isEnabled) {
            log("Activa Bluetooth y reabre la app")
            return
        }
        val bonded = adapter.bondedDevices.toList().sortedBy { d ->
            val n = (d.name ?: "").lowercase(Locale.US)
            if (n.contains("s iii") || n.contains("sgh") || n.contains("t999") || n.contains("s3")) 0 else 1
        }
        if (bonded.isEmpty()) {
            log("No hay dispositivos emparejados.")
            return
        }
        log("${bonded.size} emparejados. Toca el Galaxy S III (lista abajo del todo):")
        for (d in bonded) {
            devicesBox.addView(button("${d.name ?: "(sin nombre)"}  ${d.address}") { connect(d) })
        }
    }

    private fun connect(device: BluetoothDevice) {
        closeSocket(null)
        log("Conectando a ${device.name} ...")
        Thread {
            val started = System.nanoTime()
            try {
                BluetoothAdapter.getDefaultAdapter().cancelDiscovery()
                val s = device.createRfcommSocketToServiceRecord(UUID.fromString(ProtocolConstants.SERVICE_UUID))
                s.connect()
                socket = s
                out = s.outputStream
                log("Conectado en ${(System.nanoTime() - started) / 1_000_000} ms")
                startReader(s)
                send(MessageTypes.HELLO)
                sendAuth(null)
            } catch (e: IOException) {
                log("Fallo al conectar: $e")
            }
        }.start()
    }

    private fun startReader(s: BluetoothSocket) {
        Thread {
            try {
                val input = s.inputStream
                while (true) {
                    val m = MessageStreams.read(input)
                    val t0 = sentAt.remove(m.requestId)
                    val rtt = if (t0 != null) " (${(System.nanoTime() - t0) / 1_000_000} ms)" else ""
                    learn(m)
                    log("<- ${m.type} ${m.requestId}$rtt ${shorten(m.payload.toString())}")
                    if (m.isError && m.payload.get("code")?.asString == ErrorCodes.NOT_AUTHORIZED) {
                        log("   (Si es la primera vez: abre B en el Galaxy para abrir la ventana de 5 min y pulsa AUTH)")
                    }
                }
            } catch (e: ProtocolException) {
                if (ErrorCodes.END_OF_STREAM == e.code) log("El receptor cerró la conexión")
                else log("Error de protocolo: ${e.code}")
            } catch (e: IOException) {
                log("Conexión perdida: $e")
            } finally {
                if (socket === s) closeSocket(null)
            }
        }.start()
    }

    /** Aprende volumen, snapshot y 1ª pista de las respuestas, para los botones que los necesitan. */
    private fun learn(m: Message) {
        if (m.isError) return
        val p = m.payload
        if (p.has("music_volume")) lastVolume = p.get("music_volume").asInt
        if (p.has("music_volume_max")) lastVolumeMax = p.get("music_volume_max").asInt
        if (m.type == MessageTypes.SET_VOLUME && p.has("level")) {
            lastVolume = p.get("level").asInt
            if (p.has("max")) lastVolumeMax = p.get("max").asInt
        }
        if (m.type == MessageTypes.GET_LIBRARY) {
            if (p.has("snapshot")) snapshot = p.get("snapshot").asInt
            val tracks = p.getAsJsonArray("tracks")
            if (tracks != null && tracks.size() > 0) {
                firstTrackId = tracks.get(0).asJsonObject.get("id").asLong
            }
        }
    }

    private fun shorten(s: String): String = if (s.length <= 420) s else s.substring(0, 420) + "… (${s.length} caracteres)"

    private fun send(type: String, payload: JsonObject = JsonObject()) {
        sender.execute {
            val o = out
            if (o == null) {
                log("No conectado")
                return@execute
            }
            val id = "c" + counter.incrementAndGet()
            try {
                sentAt[id] = System.nanoTime()
                synchronized(sendLock) { MessageStreams.write(o, Message.request(id, type, payload)) }
                // El secreto y los códigos nunca se muestran en el registro.
                log("-> $type $id")
            } catch (e: IOException) {
                log("No se pudo enviar $type: $e")
                closeSocket(null)
            }
        }
    }

    private fun closeSocket(reason: String?) {
        val s = socket
        socket = null
        out = null
        if (s != null) {
            try { s.close() } catch (e: IOException) { /* ignorado */ }
            if (reason != null) log(reason)
        }
    }

    private fun log(msg: String) {
        val line = timeFmt.format(Date()) + "  " + msg + "\n"
        runOnUiThread {
            logView.append(line)
            scroll.fullScroll(View.FOCUS_DOWN)
        }
    }
}
