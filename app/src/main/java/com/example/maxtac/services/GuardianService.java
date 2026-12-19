package com.example.maxtac.services;

import android.Manifest;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.example.maxtac.AlarmActivity;
import com.example.maxtac.controllers.AlarmController;
import com.example.maxtac.controllers.NotifyController;
import com.example.maxtac.controllers.RecordController;
import com.example.maxtac.utils.Keyword;
import com.example.maxtac.utils.Prefs;
import com.example.maxtac.utils.Vosk;

import org.vosk.Model;

public final class GuardianService extends Service {

    public static final String ACTION_START = "com.example.maxtac.ACTION_START";
    public static final String ACTION_STOP = "com.example.maxtac.ACTION_STOP";
    public static final String ACTION_RELOAD = "com.example.maxtac.ACTION_RELOAD";
    public static final String ACTION_STATE = "com.example.maxtac.ACTION_STATE";
    public static final String ACTION_LEVEL = "com.example.maxtac.ACTION_LEVEL";

    public static final String EXTRA_ARMED = "armed";
    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_DB = "db";

    private static final long LEVEL_STEP_MS = 140L;
    private static volatile boolean active;

    private Prefs prefs;
    private NotifyController notify;
    private RecordController record;
    private PowerManager.WakeLock wake;
    private long lastLevelAt;
    private String stopReason;

    public static boolean running() {
        return active;
    }

    public static void start(Context ctx) {
        Intent intent = new Intent(ctx, GuardianService.class);
        intent.setAction(ACTION_START);
        ContextCompat.startForegroundService(ctx, intent);
    }

    public static void stop(Context ctx) {
        Prefs p = new Prefs(ctx);
        p.armed(false);
        active = false;
        AlarmController.stopAll();
        Intent closeAlarm = new Intent(AlarmActivity.ACTION_STOP_ALARM);
        closeAlarm.setPackage(ctx.getPackageName());
        ctx.sendBroadcast(closeAlarm);
        ctx.stopService(new Intent(ctx, GuardianService.class));
        WidgetService.refresh(ctx);
    }

    public static void reload(Context ctx) {
        if (!active) {
            return;
        }
        Intent intent = new Intent(ctx, GuardianService.class);
        intent.setAction(ACTION_RELOAD);
        ctx.startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        notify = new NotifyController(this);
        record = new RecordController(this, new RecordController.Listener() {
            @Override
            public void level(float db) {
                long now = System.currentTimeMillis();
                if (now - lastLevelAt >= LEVEL_STEP_MS) {
                    lastLevelAt = now;
                    emitLevel(db);
                }
            }

            @Override
            public void hear(String text) {
            }

            @Override
            public void hit(String word) {
                triggerAlarm(word);
            }

            @Override
            public void error(String msg) {
                shutdown(msg);
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_STOP.equals(action)) {
            shutdown(null);
            return START_NOT_STICKY;
        }

        if (ACTION_RELOAD.equals(action) && active) {
            applyConfig();
            return START_STICKY;
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            prefs.armed(false);
            active = false;
            WidgetService.refresh(this);
            emitState(false, "Thiếu quyền Micro");
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            promoteForeground();
        } catch (SecurityException err) {
            prefs.armed(false);
            active = false;
            WidgetService.refresh(this);
            emitState(false, "Thiếu quyền Micro");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!active) {
            stopReason = null;
            active = true;
            prefs.armed(true);
            acquireWake();
            WidgetService.refresh(this);
            emitState(true, "Đang tải mô hình AI...");
            bootEngine();
        } else {
            applyConfig();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        active = false;
        prefs.armed(false);
        if (record != null) {
            record.stop();
        }
        Vosk.release();
        releaseWake();
        WidgetService.refresh(this);
        String msg = stopReason != null ? stopReason : "Chạm nút để kích hoạt Max Tac";
        stopReason = null;
        emitState(false, msg);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void promoteForeground() {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                : 0;
        ServiceCompat.startForeground(
                this,
                NotifyController.ID_GUARDIAN,
                notify.guardian(prefs.keyword()),
                type
        );
    }

    private void bootEngine() {
        Vosk.load(this, new Vosk.Callback() {
            @Override
            public void ready(Model model) {
                if (!active) {
                    Vosk.release();
                    return;
                }
                record.start(
                        model,
                        Keyword.split(prefs.keyword()),
                        prefs.threshold(),
                        false
                );
                emitState(true, "Đang bảo vệ");
            }

            @Override
            public void fail(Exception err) {
                shutdown("Lỗi tải AI: " + err.getMessage());
            }
        });
    }

    private void applyConfig() {
        if (record != null) {
            record.gate(prefs.threshold());
            record.words(Keyword.split(prefs.keyword()));
        }
        promoteForeground();
        WidgetService.refresh(this);
        emitState(true, "Đang bảo vệ");
    }

    private void triggerAlarm(String word) {
        notify.alarm(word);
        Intent intent = new Intent(this, AlarmActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        intent.putExtra(AlarmActivity.EXTRA_WORD, word);
        startActivity(intent);
    }

    private void shutdown(String reason) {
        stopReason = reason;
        active = false;
        prefs.armed(false);
        if (record != null) {
            record.stop();
        }
        Vosk.release();
        releaseWake();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        WidgetService.refresh(this);
        emitState(false, reason != null ? reason : "Chạm nút để kích hoạt Max Tac");
        stopSelf();
    }

    private void acquireWake() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && wake == null) {
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "maxtac:guardian");
            wake.acquire();
        }
    }

    private void releaseWake() {
        if (wake != null && wake.isHeld()) {
            try {
                wake.release();
            } catch (Exception ignored) {
            }
        }
        wake = null;
    }

    private void emitState(boolean armed, String status) {
        Intent intent = new Intent(ACTION_STATE);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_ARMED, armed);
        intent.putExtra(EXTRA_STATUS, status);
        sendBroadcast(intent);
    }

    private void emitLevel(float db) {
        Intent intent = new Intent(ACTION_LEVEL);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_DB, db);
        sendBroadcast(intent);
    }
}
