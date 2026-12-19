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
import com.example.maxtac.utils.Prefs;
import com.google.android.material.button.MaterialButton;

public final class AlarmActivity extends AppCompatActivity {

    public static final String EXTRA_WORD = "word";
    public static final String ACTION_STOP_ALARM = "com.example.maxtac.ACTION_STOP_ALARM";

    private TextView infoView;
    private Prefs prefs;
    private AlarmController alarm;
    private NotifyController notify;
    private boolean receiverRegistered;

    private final BroadcastReceiver stopReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent != null && ACTION_STOP_ALARM.equals(intent.getAction())) {
                stopAndClose(false);
            }
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EdgeToEdge.enable(this);
        WindowInsetsControllerCompat barsCtrl =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        barsCtrl.setAppearanceLightStatusBars(true);
        barsCtrl.setAppearanceLightNavigationBars(true);
        prepareWindow();
        setContentView(R.layout.activity_alarm);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.alarmRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left + 48, bars.top + 32, bars.right + 48, bars.bottom + 32);
            return insets;
        });

        infoView = findViewById(R.id.alarmInfo);
        MaterialButton actionBtn = findViewById(R.id.alarmActionBtn);

        prefs = new Prefs(this);
        alarm = new AlarmController(this);
        notify = new NotifyController(this);

        actionBtn.setOnClickListener(v -> stopAndClose(true));
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                stopAndClose(true);
            }
        });

        IntentFilter filter = new IntentFilter(ACTION_STOP_ALARM);
        ContextCompat.registerReceiver(this, stopReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        receiverRegistered = true;

        fireAlarm();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected void onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(stopReceiver);
            receiverRegistered = false;
        }
        alarm.stop();
        notify.clearAlarm();
        WidgetService.refresh(this);
        super.onDestroy();
    }

    private void fireAlarm() {
        alarm.start(() -> runOnUiThread(() -> stopAndClose(true)));
        WidgetService.refresh(this);

        if (prefs.sms() && !prefs.phone().isEmpty()) {
            infoView.setVisibility(View.VISIBLE);
            infoView.setText("Đang gửi vị trí cho người thân...");
            notify.sms(prefs.phone(), (ok, detail) ->
                    runOnUiThread(() -> infoView.setText(detail))
            );
        } else {
            infoView.setVisibility(View.GONE);
        }
    }

    private void stopAndClose(boolean stopGuardian) {
        alarm.stop();
        notify.clearAlarm();
        if (stopGuardian) {
            GuardianService.stop(this);
        }
        WidgetService.refresh(this);
        finish();
    }

    private void prepareWindow() {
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
