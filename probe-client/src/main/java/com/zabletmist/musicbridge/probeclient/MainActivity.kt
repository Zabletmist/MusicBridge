package com.zabletmist.musicbridge.probeclient

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.zabletmist.musicbridge.protocol.ErrorCodes
import com.zabletmist.musicbridge.protocol.Message
import com.zabletmist.musicbridge.protocol.MessageStreams
import com.zabletmist.musicbridge.protocol.MessageTypes
import com.zabletmist.musicbridge.protocol.ProtocolConstants
import com.zabletmist.musicbridge.protocol.ProtocolException
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * SONDA: lista los dispositivos ya emparejados, conecta por RFCOMM con el UUID real
 * de MusicBridge y permite enviar PING / GET_STATUS / PLAY / PAUSE midiendo tiempos.
 */
class MainActivity : Activity() {
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var devicesBox: LinearLayout

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var out: OutputStream? = null
    private val sendLock = Any()
    private val counter = AtomicInteger(0)
    private val sentAt = ConcurrentHashMap<String, Long>()
    private val sender = Executors.newSingleThreadExecutor()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Arriba: registro (siempre visible). Abajo: botones y lista de dispositivos, desplazable.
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
        controls.addView(actionButton("PING", MessageTypes.PING))
        controls.addView(actionButton("GET_STATUS", MessageTypes.GET_STATUS))
        controls.addView(actionButton("GET_DEVICE_INFO", MessageTypes.GET_DEVICE_INFO))
        controls.addView(actionButton("PLAY", MessageTypes.PLAY))
        controls.addView(actionButton("PAUSE", MessageTypes.PAUSE))

        val disconnect = Button(this)
        disconnect.text = "Desconectar"
        disconnect.setOnClickListener { closeSocket("Desconexión manual") }
        controls.addView(disconnect)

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

    private fun actionButton(label: String, type: String): Button {
        val b = Button(this)
        b.text = label
        b.setOnClickListener { send(type) }
        return b
    }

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
        // Los que parecen un Galaxy S III van primero.
        val bonded = adapter.bondedDevices.toList().sortedBy { d ->
            val n = (d.name ?: "").lowercase(Locale.US)
            if (n.contains("s iii") || n.contains("sgh") || n.contains("t999") || n.contains("s3")) 0 else 1
        }
        if (bonded.isEmpty()) {
            log("No hay dispositivos emparejados. Empareja primero en Ajustes > Bluetooth.")
            return
        }
        log("${bonded.size} dispositivos emparejados. Toca el Galaxy S III (lista abajo, desplázate):")
        for (d in bonded) {
            val b = Button(this)
            b.text = "${d.name ?: "(sin nombre)"}  ${d.address}"
            b.setOnClickListener { connect(d) }
            devicesBox.addView(b)
        }
    }

    private fun connect(device: BluetoothDevice) {
        closeSocket(null)
        log("Conectando a ${device.name} ${device.address} ...")
        Thread {
            val started = System.nanoTime()
            try {
                BluetoothAdapter.getDefaultAdapter().cancelDiscovery()
                val s = device.createRfcommSocketToServiceRecord(UUID.fromString(ProtocolConstants.SERVICE_UUID))
                s.connect()
                socket = s
                out = s.outputStream
                log("Conectado en ${(System.nanoTime() - started) / 1_000_000} ms. Sin diálogo de emparejamiento = bien.")
                startReader(s)
                send(MessageTypes.PING)
                send(MessageTypes.GET_DEVICE_INFO)
                send(MessageTypes.GET_STATUS)
            } catch (e: IOException) {
                log("Fallo al conectar tras ${(System.nanoTime() - started) / 1_000_000} ms: $e")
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
                    log("<- ${m.type} ${m.requestId}$rtt ${m.payload}")
                }
            } catch (e: ProtocolException) {
                if (ErrorCodes.END_OF_STREAM == e.code) log("El servidor cerró la conexión")
                else log("Error de protocolo: ${e.code}")
            } catch (e: IOException) {
                log("Conexión perdida: $e")
            } finally {
                if (socket === s) closeSocket(null)
            }
        }.start()
    }

    private fun send(type: String) {
        sender.execute {
            val o = out
            if (o == null) {
                log("No conectado")
                return@execute
            }
            val id = "c" + counter.incrementAndGet()
            try {
                sentAt[id] = System.nanoTime()
                synchronized(sendLock) { MessageStreams.write(o, Message.request(id, type)) }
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
