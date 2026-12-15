package com.zabletmist.musicbridge.probeserver;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import com.google.gson.JsonObject;
import com.zabletmist.musicbridge.protocol.ErrorCodes;
import com.zabletmist.musicbridge.protocol.Message;
import com.zabletmist.musicbridge.protocol.MessageStreams;
import com.zabletmist.musicbridge.protocol.MessageTypes;
import com.zabletmist.musicbridge.protocol.ProtocolConstants;
import com.zabletmist.musicbridge.protocol.ProtocolException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/**
 * SONDA: servicio en primer plano con servidor RFCOMM y reproductor mínimo.
 * Sin autorización (cualquier dispositivo emparejado puede usarla): solo para diagnóstico.
 */
public class ProbeServerService extends Service {
    static final String ACTION_TOGGLE_WAKELOCK = "mb.probe.TOGGLE_WAKELOCK";
    static final String ACTION_TOGGLE_MP_WAKEMODE = "mb.probe.TOGGLE_MP_WAKEMODE";
    static final String ACTION_LOCAL_PLAY = "mb.probe.LOCAL_PLAY";
    static final String ACTION_LOCAL_PAUSE = "mb.probe.LOCAL_PAUSE";

    static volatile boolean serviceWakeLockHeld = false;

    private volatile boolean stopping = false;
    private volatile BluetoothServerSocket serverSocket;
    private volatile BluetoothSocket clientSocket;
    private Thread acceptThread;
    private PowerManager.WakeLock wakeLock;
    private ProbePlayer player;
    private int clientCount = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        player = new ProbePlayer(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, buildNotification());
        String action = intent == null ? null : intent.getAction();
        if (ACTION_TOGGLE_WAKELOCK.equals(action)) {
            toggleWakeLock();
        } else if (ACTION_TOGGLE_MP_WAKEMODE.equals(action)) {
            ProbePlayer.useMediaPlayerWakeMode = !ProbePlayer.useMediaPlayerWakeMode;
            ProbeLog.add("MediaPlayer.setWakeMode: " + (ProbePlayer.useMediaPlayerWakeMode ? "SI" : "NO")
                    + " (se aplica a la próxima pista creada)");
        } else if (ACTION_LOCAL_PLAY.equals(action)) {
            String err = player.play();
            ProbeLog.add(err == null ? "Reproducción local iniciada" : "Fallo local: " + err);
        } else if (ACTION_LOCAL_PAUSE.equals(action)) {
            player.pause();
        }
        if (acceptThread == null || !acceptThread.isAlive()) {
            acceptThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    serverLoop();
                }
            }, "mb-probe-accept");
            acceptThread.start();
            ProbeLog.add("Servicio iniciado");
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopping = true;
        closeQuietly(serverSocket);
        closeQuietly(clientSocket);
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        serviceWakeLockHeld = false;
        player.release();
        ProbeLog.add("Servicio detenido");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this)
                .setContentTitle("MusicBridge sonda")
                .setContentText("Servidor Bluetooth activo")
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi)
                .build();
    }

    private void toggleWakeLock() {
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MBProbe");
            wakeLock.setReferenceCounted(false);
        }
        if (wakeLock.isHeld()) {
            wakeLock.release();
        } else {
            wakeLock.acquire();
        }
        serviceWakeLockHeld = wakeLock.isHeld();
        ProbeLog.add("Wake lock del servicio: " + (serviceWakeLockHeld ? "ACTIVO" : "liberado"));
    }

    private void serverLoop() {
        while (!stopping) {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                ProbeLog.add("Este dispositivo no tiene Bluetooth");
                sleep(10000);
                continue;
            }
            if (!adapter.isEnabled()) {
                ProbeLog.add("Bluetooth apagado; esperando a que se active");
                sleep(3000);
                continue;
            }
            BluetoothServerSocket ss = null;
            try {
                ss = adapter.listenUsingRfcommWithServiceRecord(
                        ProtocolConstants.SERVICE_NAME, UUID.fromString(ProtocolConstants.SERVICE_UUID));
                serverSocket = ss;
                ProbeLog.add("Escuchando RFCOMM (UUID " + ProtocolConstants.SERVICE_UUID + ")");
                while (!stopping) {
                    BluetoothSocket s = ss.accept();
                    handleClient(s);
                }
            } catch (IOException e) {
                if (!stopping) {
                    ProbeLog.add("Servidor RFCOMM interrumpido: " + e);
                    sleep(2000);
                }
            } finally {
                closeQuietly(ss);
                serverSocket = null;
            }
        }
    }

    private void handleClient(BluetoothSocket socket) {
        clientSocket = socket;
        BluetoothDevice d = socket.getRemoteDevice();
        clientCount++;
        ProbeLog.add("Cliente #" + clientCount + " conectado: " + d.getName() + " " + d.getAddress()
                + " (bond=" + d.getBondState() + ", 12=emparejado)");
        try {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            while (!stopping) {
                Message req;
                try {
                    req = MessageStreams.read(in);
                } catch (ProtocolException e) {
                    if (ErrorCodes.END_OF_STREAM.equals(e.getCode())) {
                        ProbeLog.add("Cliente cerró la conexión");
                    } else {
                        ProbeLog.add("Error de protocolo, cierro sesión: " + e.getCode());
                    }
                    break;
                }
                ProbeLog.add("<- " + req.getType() + " " + req.getRequestId());
                MessageStreams.write(out, handle(req));
            }
        } catch (IOException e) {
            ProbeLog.add("Conexión perdida: " + e);
        } finally {
            closeQuietly(socket);
            clientSocket = null;
            ProbeLog.add("Sesión cerrada; la música NO se detiene. Vuelvo a escuchar.");
        }
    }

    private Message handle(Message req) {
        String type = req.getType();
        JsonObject p = new JsonObject();
        if (MessageTypes.PING.equals(type)) {
            p.addProperty("server_time_ms", Long.valueOf(System.currentTimeMillis()));
            return Message.success(req, p);
        }
        if (MessageTypes.GET_DEVICE_INFO.equals(type)) {
            p.addProperty("manufacturer", Build.MANUFACTURER);
            p.addProperty("model", Build.MODEL);
            p.addProperty("android", Build.VERSION.RELEASE);
            p.addProperty("sdk_int", Integer.valueOf(Build.VERSION.SDK_INT));
            p.addProperty("abi", Build.CPU_ABI);
            return Message.success(req, p);
        }
        if (MessageTypes.GET_STATUS.equals(type)) {
            player.fillStatus(p);
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            p.addProperty("music_volume", Integer.valueOf(am.getStreamVolume(AudioManager.STREAM_MUSIC)));
            p.addProperty("music_volume_max", Integer.valueOf(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)));
            p.addProperty("a2dp_on", Boolean.valueOf(am.isBluetoothA2dpOn()));
            p.addProperty("wired_headset_on", Boolean.valueOf(am.isWiredHeadsetOn()));
            p.addProperty("service_wakelock", Boolean.valueOf(serviceWakeLockHeld));
            p.addProperty("mp_wakemode", Boolean.valueOf(ProbePlayer.useMediaPlayerWakeMode));
            return Message.success(req, p);
        }
        if (MessageTypes.PLAY.equals(type)) {
            String err = player.play();
            if (err != null) {
                return Message.error(req.getRequestId(), ErrorCodes.INTERNAL_ERROR, err);
            }
            return Message.success(req, p);
        }
        if (MessageTypes.PAUSE.equals(type)) {
            player.pause();
            return Message.success(req, p);
        }
        return Message.error(req.getRequestId(), ErrorCodes.UNKNOWN_TYPE, "Tipo no soportado por la sonda: " + type);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(BluetoothServerSocket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(BluetoothSocket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }
}
