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
import com.example.maxtac.R;
import com.example.maxtac.controllers.AlarmController;
import com.example.maxtac.controllers.NotifyController;
import com.example.maxtac.controllers.RecordController;
import com.example.maxtac.utils.Keyword;
import com.example.maxtac.utils.Lang;
import com.example.maxtac.utils.Prefs;
import com.example.maxtac.utils.Sherpa;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;

public final class GuardianService extends Service {

    public static final String START = "com.example.maxtac.ACTION_START";
    public static final String STOP = "com.example.maxtac.ACTION_STOP";
    public static final String RELOAD = "com.example.maxtac.ACTION_RELOAD";
    public static final String STATE = "com.example.maxtac.ACTION_STATE";

    public static final String ARMED = "armed";
    public static final String STATUS = "status";

    private static volatile boolean active;
    private static volatile String note = "";

    private Prefs prefs;
    private AlarmController alarm;
    private NotifyController notify;
    private RecordController record;
    private PowerManager.WakeLock wake;
    private String reason;

    public static boolean running() {
        return active;
    }

    public static String note() {
        return note;
    }

    public static void start(Context ctx) {
        Intent intent = new Intent(ctx, GuardianService.class);
        intent.setAction(START);
        ContextCompat.startForegroundService(ctx, intent);
    }

    public static void stop(Context ctx) {
        Prefs p = new Prefs(ctx);
        p.armed(false);
        active = false;
        AlarmController.halt();
        new NotifyController(ctx).clear();
        Intent close = new Intent(AlarmActivity.STOP);
        close.setPackage(ctx.getPackageName());
        ctx.sendBroadcast(close);
        ctx.stopService(new Intent(ctx, GuardianService.class));
        WidgetService.refresh(ctx);
    }

    public static void reload(Context ctx) {
        if (!active) {
            return;
        }
        Intent intent = new Intent(ctx, GuardianService.class);
        intent.setAction(RELOAD);
        ctx.startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        alarm = new AlarmController(this);
        notify = new NotifyController(this);
        record = new RecordController(this, new RecordController.Listener() {
            @Override
            public void level(float db) {
            }

            @Override
            public void hear(String text) {
            }

            @Override
            public void hit(String word) {
                trigger(word);
            }

            @Override
            public void error(String msg) {
                shutdown(msg);
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : START;

        if (STOP.equals(action)) {
            shutdown(null);
            return START_NOT_STICKY;
        }

        if (RELOAD.equals(action) && active) {
            apply();
            return START_STICKY;
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            prefs.armed(false);
            active = false;
            WidgetService.refresh(this);
            emit(false, Lang.text(this, R.string.svc_need_mic));
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            foreground();
        } catch (SecurityException err) {
            prefs.armed(false);
            active = false;
            WidgetService.refresh(this);
            emit(false, Lang.text(this, R.string.svc_need_mic));
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!active) {
            reason = null;
            active = true;
            prefs.armed(true);
            acquire();
            WidgetService.refresh(this);
            emit(true, Lang.text(this, R.string.svc_loading_ai));
            boot();
        } else {
            apply();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        active = false;
        prefs.armed(false);
        AlarmController.halt();
        if (notify != null) {
            notify.clear();
        }
        if (record != null) {
            record.stop();
        }
        Sherpa.release();
        release();
        WidgetService.refresh(this);
        String msg = reason != null ? reason : Lang.text(this, R.string.hero_idle);
        reason = null;
        emit(false, msg);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void foreground() {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                : 0;
        ServiceCompat.startForeground(
                this,
                NotifyController.GUARDIAN_ID,
                notify.guardian(prefs.keyword()),
                type
        );
    }

    private void boot() {
        Sherpa.load(this, new Sherpa.Callback() {
            @Override
            public void ready(OfflineRecognizer engine) {
                if (!active) {
                    Sherpa.release();
                    return;
                }
                record.start(
                        engine,
                        Keyword.split(prefs.keyword()),
                        prefs.threshold(),
                        false
                );
                emit(true, Lang.text(GuardianService.this, R.string.svc_protecting));
            }

            @Override
            public void fail(Exception err) {
                shutdown(Lang.text(GuardianService.this, R.string.test_load_error, err.getMessage()));
            }
        });
    }

    private void apply() {
        if (record != null) {
            record.gate(prefs.threshold());
            record.words(Keyword.split(prefs.keyword()));
        }
        foreground();
        WidgetService.refresh(this);
        emit(true, Lang.text(this, R.string.svc_protecting));
    }

    private void trigger(String word) {
        if (AlarmController.ringing()) {
            return;
        }
        alarm.start(() -> {
            notify.clear();
            Intent close = new Intent(AlarmActivity.STOP);
            close.setPackage(getPackageName());
            sendBroadcast(close);
            WidgetService.refresh(this);
        });
        if (prefs.sms() && !prefs.phone().isEmpty()) {
            note = Lang.text(this, R.string.alarm_sending);
            emit(note);
            notify.sms(prefs.phone(), (ok, detail) -> {
                note = detail;
                emit(detail);
            });
        } else {
            note = "";
            emit("");
        }
        notify.alarm(word);
        WidgetService.refresh(this);

        Intent intent = new Intent(this, AlarmActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        intent.putExtra(AlarmActivity.WORD, word);
        try {
            startActivity(intent);
        } catch (Exception ignored) {
        }
    }

    private void shutdown(String msg) {
        reason = msg;
        active = false;
        prefs.armed(false);
        AlarmController.halt();
        if (notify != null) {
            notify.clear();
        }
        if (record != null) {
            record.stop();
        }
        Sherpa.release();
        release();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        WidgetService.refresh(this);
        emit(false, msg != null ? msg : Lang.text(this, R.string.hero_idle));
        stopSelf();
    }

    private void acquire() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && wake == null) {
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "maxtac:guardian");
            wake.acquire();
        }
    }

    private void release() {
        if (wake != null && wake.isHeld()) {
            try {
                wake.release();
            } catch (Exception ignored) {
            }
        }
        wake = null;
    }

    private void emit(boolean armed, String status) {
        Intent intent = new Intent(STATE);
        intent.setPackage(getPackageName());
        intent.putExtra(ARMED, armed);
        intent.putExtra(STATUS, status);
        sendBroadcast(intent);
    }

    private void emit(String text) {
        Intent intent = new Intent(AlarmActivity.NOTE);
        intent.setPackage(getPackageName());
        intent.putExtra(AlarmActivity.TEXT, text);
        sendBroadcast(intent);
    }
}
