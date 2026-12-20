package com.example.maxtac;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.example.maxtac.controllers.AlarmController;
import com.example.maxtac.controllers.NotifyController;
import com.example.maxtac.services.GuardianService;
import com.example.maxtac.services.WidgetService;
import com.example.maxtac.utils.Lang;
import com.google.android.material.button.MaterialButton;

public final class AlarmActivity extends AppCompatActivity {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Lang.wrap(base));
    }

    public static final String WORD = "word";
    public static final String STOP = "com.example.maxtac.ACTION_STOP_ALARM";
    public static final String NOTE = "com.example.maxtac.ACTION_NOTE";
    public static final String TEXT = "text";

    private TextView info;
    private AlarmController alarm;
    private NotifyController notify;
    private boolean registered;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null) {
                return;
            }
            String action = intent.getAction();
            if (STOP.equals(action)) {
                close();
            } else if (NOTE.equals(action)) {
                render(intent.getStringExtra(TEXT));
            }
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EdgeToEdge.enable(this);
        WindowInsetsControllerCompat ctrl =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        ctrl.setAppearanceLightStatusBars(true);
        ctrl.setAppearanceLightNavigationBars(true);
        window();
        setContentView(R.layout.activity_alarm);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.alarmRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left + 48, bars.top + 32, bars.right + 48, bars.bottom + 32);
            return insets;
        });

        info = findViewById(R.id.alarmInfo);
        MaterialButton action = findViewById(R.id.alarmActionBtn);

        alarm = new AlarmController(this);
        notify = new NotifyController(this);

        action.setOnClickListener(v -> close());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                close();
            }
        });

        IntentFilter filter = new IntentFilter();
        filter.addAction(STOP);
        filter.addAction(NOTE);
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        registered = true;

        fire();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        fire();
    }

    @Override
    protected void onDestroy() {
        if (registered) {
            unregisterReceiver(receiver);
            registered = false;
        }
        super.onDestroy();
    }

    private void fire() {
        if (!AlarmController.ringing()) {
            alarm.start(() -> runOnUiThread(this::close));
        }
        WidgetService.refresh(this);
        render(GuardianService.note());
    }

    private void render(String text) {
        if (text != null && !text.isEmpty()) {
            info.setVisibility(View.VISIBLE);
            info.setText(text);
        } else {
            info.setVisibility(View.GONE);
        }
    }

    private void close() {
        AlarmController.halt();
        notify.clear();
        WidgetService.refresh(this);
        finish();
    }

    private void window() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            );
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
