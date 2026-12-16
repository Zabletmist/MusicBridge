package com.zabletmist.musicreceiver;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.zabletmist.musicbridge.protocol.AuthPolicy;

/**
 * Pantalla mínima (el Galaxy tiene la pantalla dañada: solo hay que abrirla una vez).
 * Al abrirse arranca el servicio y, si nadie está autorizado, abre la ventana de 5 min.
 */
public class MainActivity extends Activity {
    private final Handler handler = new Handler();
    private TextView statusView;
    private TextView logView;
    private AuthPolicy auth;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            render();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        auth = ReceiverApp.auth(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);

        statusView = new TextView(this);
        statusView.setTextSize(16);
        root.addView(statusView);

        Button open = new Button(this);
        open.setText("Abrir ventana de autorización (5 min)");
        open.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendToService(ReceiverService.ACTION_OPEN_FIRST_WINDOW);
            }
        });
        root.addView(open);

        Button reset = new Button(this);
        reset.setText("Restablecer autorización");
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage("Se olvidará el dispositivo autorizado. ¿Continuar?")
                        .setNegativeButton("Cancelar", null)
                        .setPositiveButton("Restablecer", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                sendToService(ReceiverService.ACTION_RESET_AUTH);
                            }
                        })
                        .show();
            }
        });
        root.addView(reset);

        Button stop = new Button(this);
        stop.setText("Detener servicio");
        stop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, ReceiverService.class));
            }
        });
        root.addView(stop);

        logView = new TextView(this);
        logView.setTextSize(12);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(logView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter != null && !adapter.isEnabled()) {
            // Android pide confirmación; no se activa en silencio.
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 1);
        }

        // Primera vez: arrancar y abrir la ventana sin más toques.
        sendToService(auth.isEnrolled() ? null : ReceiverService.ACTION_OPEN_FIRST_WINDOW);
    }

    private void sendToService(String action) {
        Intent i = new Intent(this, ReceiverService.class);
        if (action != null) {
            i.setAction(action);
        }
        startService(i);
    }

    private void render() {
        StringBuilder sb = new StringBuilder();
        sb.append("MusicBridge Receptor 0.1.0 (etapa 3)\n");
        if (auth.isEnrolled()) {
            sb.append("Dispositivo autorizado: sí\n");
        } else {
            sb.append("Dispositivo autorizado: NO\n");
        }
        if (auth.isWindowOpen()) {
            long s = auth.windowRemainingMs() / 1000L;
            sb.append("Ventana de autorización: ABIERTA (").append(s / 60).append(" min ")
                    .append(s % 60).append(" s)\n");
        } else {
            sb.append("Ventana de autorización: cerrada\n");
        }
        statusView.setText(sb.toString());
        logView.setText(ReceiverLog.snapshot());
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }
}
