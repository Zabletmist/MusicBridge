package com.zabletmist.musicbridge.probeserver;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** SONDA: al abrirse arranca el servicio sola; los botones solo sirven para las pruebas. */
public class MainActivity extends Activity {
    private TextView logView;
    private ScrollView scroll;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 16, 16, 16);

        root.addView(button("Wake lock del servicio (alternar)", ProbeServerService.ACTION_TOGGLE_WAKELOCK));
        root.addView(button("MediaPlayer wake mode (alternar)", ProbeServerService.ACTION_TOGGLE_MP_WAKEMODE));
        root.addView(button("Reproducir música local", ProbeServerService.ACTION_LOCAL_PLAY));
        root.addView(button("Pausar música local", ProbeServerService.ACTION_LOCAL_PAUSE));

        Button stop = new Button(this);
        stop.setText("Detener servicio");
        stop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, ProbeServerService.class));
            }
        });
        root.addView(stop);

        logView = new TextView(this);
        logView.setTextSize(12);
        scroll = new ScrollView(this);
        scroll.addView(logView);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter != null && !adapter.isEnabled()) {
            // Android pide confirmación al usuario; no se activa en silencio.
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 1);
        }
        startService(new Intent(this, ProbeServerService.class));
    }

    private Button button(String text, final String action) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(MainActivity.this, ProbeServerService.class);
                i.setAction(action);
                startService(i);
            }
        });
        return b;
    }

    @Override
    protected void onResume() {
        super.onResume();
        logView.setText(ProbeLog.snapshot());
        ProbeLog.setListener(new ProbeLog.Listener() {
            @Override
            public void onLine(final String line) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        logView.append(line + "\n");
                        scroll.fullScroll(View.FOCUS_DOWN);
                    }
                });
            }
        });
    }

    @Override
    protected void onPause() {
        ProbeLog.setListener(null);
        super.onPause();
    }
}
