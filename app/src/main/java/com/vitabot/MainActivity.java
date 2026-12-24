package com.vitabot;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private TextView tv;
    private final Handler h = new Handler();
    private MediaProjectionManager mpm;
    private SharedPreferences prefs;
    private final Runnable tick = new Runnable() {
        public void run() {
            tv.setText(BotService.status + "\n\n" + BotService.logTail());
            h.postDelayed(this, 700);
        }
    };

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        prefs = getSharedPreferences("vita", Context.MODE_PRIVATE);
        BotService.resCode = prefs.getInt("resCode", -999);
        try { BotService.data = prefs.getParcelable("data"); } catch (Throwable t) { }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);
        Button toggle = new Button(this);
        toggle.setText("Старт / Стоп");
        toggle.setOnClickListener(v -> {
            if (BotService.running) { BotService.running = false; return; }
            if (BotService.resCode != -999 && BotService.data != null) {
                BotService.running = true;
            } else {
                startActivityForResult(mpm.createScreenCaptureIntent(), 1);
            }
        });
        Button acc = new Button(this);
        acc.setText("Настройки спец. возможностей");
        acc.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        tv = new TextView(this);
        tv.setTextSize(13);
        ScrollView sc = new ScrollView(this);
        sc.addView(tv);
        root.addView(toggle);
        root.addView(acc);
        root.addView(sc, new LinearLayout.LayoutParams(-1, -1));
        setContentView(root);
        h.post(tick);
    }

    protected void onActivityResult(int req, int res, Intent d) {
        super.onActivityResult(req, res, d);
        if (req == 1 && res == RESULT_OK && d != null) {
            BotService.resCode = res;
            BotService.data = d;
            prefs.edit().putInt("resCode", res).putParcelable("data", d).apply();
            BotService.running = true;
            Toast.makeText(this, "Захват включён, бот играет", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "Разрешение не дано", Toast.LENGTH_SHORT).show();
        }
    }
}
