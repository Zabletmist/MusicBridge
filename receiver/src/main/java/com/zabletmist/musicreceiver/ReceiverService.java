package com.zabletmist.musicreceiver;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import com.google.gson.JsonObject;
import com.zabletmist.musicbridge.protocol.AuthPolicy;
import com.zabletmist.musicbridge.protocol.ErrorCodes;
import com.zabletmist.musicbridge.protocol.Message;
import com.zabletmist.musicbridge.protocol.MessageStreams;
import com.zabletmist.musicbridge.protocol.MusicEngine;
import com.zabletmist.musicbridge.protocol.ProtocolConstants;
import com.zabletmist.musicbridge.protocol.ProtocolException;
import com.zabletmist.musicbridge.protocol.ReceiverSession;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Etapa 2: servicio en primer plano con servidor RFCOMM (socket seguro) y autorización.
 * Todavía no reproduce música (Etapa 3).
 */
public class ReceiverService extends Service {
    static final String ACTION_OPEN_FIRST_WINDOW = "mb.receiver.OPEN_FIRST_WINDOW";
    static final String ACTION_RESET_AUTH = "mb.receiver.RESET_AUTH";

    /** Sesiones simultáneas máximas (el Moto actual y un teléfono nuevo durante el cambio). */
    private static final int MAX_SESSIONS = 3;

    private volatile boolean stopping = false;
    private volatile BluetoothServerSocket serverSocket;
    private Thread acceptThread;
    private PowerManager.WakeLock wakeLock;
    private ScheduledExecutorService watchdog;
    private final AtomicInteger activeSessions = new AtomicInteger(0);
    private AuthPolicy auth;
    private PlayerEngine engine;

    @Override
    public void onCreate() {
        super.onCreate();
        auth = ReceiverApp.auth(this);
        engine = new PlayerEngine(this);
        engine.setListener(new PlayerEngine.Listener() {
            @Override
            public void onChanged() {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                nm.notify(1, buildNotification());
            }
        });
        watchdog = Executors.newSingleThreadScheduledExecutor();
        // Wake lock parcial: el Galaxy no tiene pantalla utilizable y no se puede "despertar" tocándolo.
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MusicBridgeReceiver");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, buildNotification());
        String action = intent == null ? null : intent.getAction();
        if (ACTION_OPEN_FIRST_WINDOW.equals(action)) {
            if (auth.openFirstWindow()) {
                ReceiverLog.add("Ventana de autorización abierta (5 min). Conecta el controlador.");
            }
        } else if (ACTION_RESET_AUTH.equals(action)) {
            auth.reset();
            ReceiverLog.add("Autorización restablecida. Nadie está autorizado.");
        }
        if (acceptThread == null || !acceptThread.isAlive()) {
            acceptThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    serverLoop();
                }
            }, "mb-accept");
            acceptThread.start();
            ReceiverLog.add("Servicio iniciado");
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopping = true;
        closeQuietly(serverSocket);
        watchdog.shutdownNow();
        engine.setListener(null);
        engine.release();
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        ReceiverLog.add("Servicio detenido");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT);
        String title = engine == null ? null : engine.nowTitle();
        String text = title == null ? "Receptor Bluetooth activo"
                : (engine.isPlayingNow() ? "Reproduciendo: " : "En pausa: ") + title;
        return new Notification.Builder(this)
                .setContentTitle("MusicBridge")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(pi)
                .build();
    }

    // --- servidor ---

    private void serverLoop() {
        while (!stopping) {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                ReceiverLog.add("Este dispositivo no tiene Bluetooth");
                sleep(10000);
                continue;
            }
            if (!adapter.isEnabled()) {
                // Se vuelve a intentar solo cuando alguien active el Bluetooth.
                sleep(3000);
                continue;
            }
            BluetoothServerSocket ss = null;
            try {
                // Socket SEGURO (nunca la variante "insecure").
                ss = adapter.listenUsingRfcommWithServiceRecord(
                        ProtocolConstants.SERVICE_NAME, UUID.fromString(ProtocolConstants.SERVICE_UUID));
                serverSocket = ss;
                ReceiverLog.add("Escuchando RFCOMM");
                while (!stopping) {
                    final BluetoothSocket s = ss.accept();
                    if (activeSessions.incrementAndGet() > MAX_SESSIONS) {
                        activeSessions.decrementAndGet();
                        ReceiverLog.add("Demasiadas sesiones: conexión rechazada");
                        closeQuietly(s);
                        continue;
                    }
                    Thread t = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                runSession(s);
                            } finally {
                                activeSessions.decrementAndGet();
                            }
                        }
                    }, "mb-session");
                    t.start();
                }
            } catch (IOException e) {
                if (!stopping) {
                    ReceiverLog.add("Servidor RFCOMM interrumpido: " + e.getMessage());
                    sleep(2000);
                }
            } finally {
                closeQuietly(ss);
                serverSocket = null;
            }
        }
    }

    private void runSession(final BluetoothSocket socket) {
        BluetoothDevice d = socket.getRemoteDevice();
        boolean bonded = d.getBondState() == BluetoothDevice.BOND_BONDED;
        String mac = d.getAddress();
        ReceiverLog.add("Conexión de " + shortMac(mac) + (bonded ? " (emparejado)" : " (NO emparejado)"));

        final ReceiverSession session = new ReceiverSession(auth, new HostImpl(), mac, bonded,
                new ReceiverSession.WallClock() {
                    @Override
                    public long wallTimeMs() {
                        return System.currentTimeMillis();
                    }
                });

        // Vigilante: BluetoothSocket no tiene timeout de lectura; se cierra el socket desde otro hilo.
        watchdog.schedule(new Runnable() {
            @Override
            public void run() {
                if (!session.isAuthenticated()) {
                    ReceiverLog.add("Tiempo de autenticación agotado: cierro la conexión");
                    closeQuietly(socket);
                }
            }
        }, ProtocolConstants.AUTH_TIMEOUT_MS, TimeUnit.MILLISECONDS);

        try {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            boolean wasAuthenticated = false;
            while (!stopping) {
                Message req;
                try {
                    req = MessageStreams.read(in);
                } catch (ProtocolException e) {
                    if (ErrorCodes.isFramingError(e.getCode())) {
                        if (!ErrorCodes.END_OF_STREAM.equals(e.getCode())) {
                            ReceiverLog.add("Error de framing, cierro sesión: " + e.getCode());
                        }
                        break;
                    }
                    // Contenido ilegible pero flujo sincronizado: se responde ERROR y se sigue.
                    MessageStreams.write(out, session.onBadMessage(e));
                    if (session.isCloseRequested()) {
                        break;
                    }
                    continue;
                }
                Message resp;
                try {
                    resp = session.handle(req);
                } catch (RuntimeException e) {
                    ReceiverLog.add("Error interno: " + e);
                    resp = Message.error(req.getRequestId(), ErrorCodes.INTERNAL_ERROR, "Error interno");
                }
                MessageStreams.write(out, resp);
                if (session.isAuthenticated() && !wasAuthenticated) {
                    wasAuthenticated = true;
                    ReceiverLog.add("Sesión autenticada: " + shortMac(mac));
                }
                if (session.isCloseRequested()) {
                    break;
                }
            }
        } catch (IOException e) {
            ReceiverLog.add("Conexión perdida: " + e.getMessage());
        } finally {
            closeQuietly(socket);
            ReceiverLog.add("Sesión cerrada (" + shortMac(mac) + ")");
        }
    }

    private final class HostImpl implements ReceiverSession.Host {
        @Override
        public String appVersion() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception e) {
                return "?";
            }
        }

        @Override
        public JsonObject deviceInfo() {
            JsonObject p = new JsonObject();
            p.addProperty("manufacturer", Build.MANUFACTURER);
            p.addProperty("model", Build.MODEL);
            p.addProperty("android", Build.VERSION.RELEASE);
            p.addProperty("sdk_int", Integer.valueOf(Build.VERSION.SDK_INT));
            p.addProperty("abi", Build.CPU_ABI);
            return p;
        }

        @Override
        public JsonObject status() {
            JsonObject p = new JsonObject();
            p.addProperty("service_wakelock", Boolean.valueOf(wakeLock != null && wakeLock.isHeld()));
            p.addProperty("active_sessions", Integer.valueOf(activeSessions.get()));
            addBattery(p);
            return p;
        }

        @Override
        public MusicEngine music() {
            return engine;
        }
    }

    /** Batería del Galaxy: porcentaje (0-100, o -1 si no se pudo leer) y si está cargando. */
    private void addBattery(JsonObject p) {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int percent = -1;
        boolean charging = false;
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) {
                percent = (int) ((level * 100L) / scale);
            }
            int status = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
        }
        p.addProperty("battery_percent", Integer.valueOf(percent));
        p.addProperty("battery_charging", Boolean.valueOf(charging));
    }

    /** Solo los últimos 3 bytes de la MAC en el registro. */
    private static String shortMac(String mac) {
        return mac != null && mac.length() >= 8 ? "..:" + mac.substring(mac.length() - 8) : "?";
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
