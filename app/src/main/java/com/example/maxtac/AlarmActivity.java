package com.example.maxtac;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.RelativeLayout;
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
import com.example.maxtac.utils.Prefs;
import com.google.android.material.button.MaterialButton;

public final class AlarmActivity extends AppCompatActivity {

    public static final String EXTRA_WORD = "word";

    private RelativeLayout root;
    private ImageView badge;
    private TextView heading;
    private TextView countView;
    private TextView infoView;
    private MaterialButton actionBtn;
    private WindowInsetsControllerCompat barsCtrl;

    private Prefs prefs;
    private AlarmController alarm;
    private NotifyController notify;
    private Vibrator vibrator;
    private CountDownTimer timer;
    private boolean triggered;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EdgeToEdge.enable(this);
        barsCtrl = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        barsCtrl.setAppearanceLightStatusBars(true);
        barsCtrl.setAppearanceLightNavigationBars(true);
        prepareWindow();
        setContentView(R.layout.activity_alarm);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.alarmRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left + 48, bars.top + 32, bars.right + 48, bars.bottom + 32);
            return insets;
        });

        root = findViewById(R.id.alarmRoot);
        badge = findViewById(R.id.alarmBadge);
        heading = findViewById(R.id.alarmHeading);
        countView = findViewById(R.id.alarmCount);
        infoView = findViewById(R.id.alarmInfo);
        actionBtn = findViewById(R.id.alarmActionBtn);

        prefs = new Prefs(this);
        alarm = new AlarmController(this);
        notify = new NotifyController(this);
        vibrator = resolveVibrator();

        actionBtn.setOnClickListener(v -> cancelAndExit());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (!triggered) {
                    cancelAndExit();
                }
            }
        });

        startGrace();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected void onDestroy() {
        stopGrace();
        alarm.stop();
        notify.clearAlarm();
        super.onDestroy();
    }

    private void startGrace() {
        triggered = false;
        pulseVibrate();

        long totalMs = Prefs.GRACE * 1000L;
        countView.setText(String.valueOf(Prefs.GRACE));

        timer = new CountDownTimer(totalMs, 250L) {
            @Override
            public void onTick(long leftMs) {
                int sec = (int) Math.ceil(leftMs / 1000.0);
                countView.setText(String.valueOf(Math.max(1, sec)));
            }

            @Override
            public void onFinish() {
                fireAlarm();
            }
        };
        timer.start();
    }

    private void fireAlarm() {
        triggered = true;
        stopVibrate();

        int white = ContextCompat.getColor(this, R.color.white);
        int dark = ContextCompat.getColor(this, R.color.brand_dark);

        barsCtrl.setAppearanceLightStatusBars(false);
        barsCtrl.setAppearanceLightNavigationBars(false);
        root.setBackgroundColor(dark);
        badge.setImageTintList(ColorStateList.valueOf(white));
        heading.setText("ĐANG BÁO ĐỘNG");
        heading.setTextColor(white);
        countView.setText("SOS");
        countView.setTextSize(42f);

        actionBtn.setText("DỪNG");
        actionBtn.setTextColor(dark);
        actionBtn.setBackgroundTintList(ColorStateList.valueOf(white));

        alarm.start(() -> runOnUiThread(this::cancelAndExit));

        if (prefs.sms() && !prefs.phone().isEmpty()) {
            infoView.setVisibility(View.VISIBLE);
            infoView.setTextColor(0xFFCBD5E1);
            infoView.setText("Đang gửi vị trí cho người thân...");
            notify.sms(prefs.phone(), (ok, detail) ->
                    runOnUiThread(() -> infoView.setText(detail))
            );
        } else {
            infoView.setVisibility(View.GONE);
        }
    }

    private void cancelAndExit() {
        stopGrace();
        alarm.stop();
        notify.clearAlarm();
        finish();
    }

    private void stopGrace() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
        stopVibrate();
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

    private Vibrator resolveVibrator() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return vm != null ? vm.getDefaultVibrator() : null;
        }
        return (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
    }

    private void pulseVibrate() {
        if (vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        long[] pattern = new long[]{0, 320, 180, 320, 180};
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
        } else {
            vibrator.vibrate(pattern, 0);
        }
    }

    private void stopVibrate() {
        if (vibrator != null) {
            vibrator.cancel();
        }
    }
}
