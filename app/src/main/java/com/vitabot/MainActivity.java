package com.vitabot;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.LinearLayout;

public class MainActivity extends Activity {
    private TextView tv;
    private final Handler h = new Handler();
    private final Runnable tick = new Runnable() {
        public void run() {
            tv.setText(BotService.status + "\n\n" + BotService.logTail());
            h.postDelayed(this, 1000);
        }
    };

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);
        Button toggle = new Button(this);
        toggle.setText("Старт / Стоп");
        toggle.setOnClickListener(v -> BotService.running = !BotService.running);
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
}
