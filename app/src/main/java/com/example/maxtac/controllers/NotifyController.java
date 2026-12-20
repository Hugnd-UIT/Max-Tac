package com.example.maxtac.controllers;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.telephony.SmsManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.core.location.LocationManagerCompat;
import androidx.core.os.CancellationSignal;

import com.example.maxtac.AlarmActivity;
import com.example.maxtac.MainActivity;
import com.example.maxtac.R;
import com.example.maxtac.services.GuardianService;
import com.example.maxtac.services.WidgetService;
import com.example.maxtac.utils.Lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class NotifyController {

    public static final String GUARDIAN = "maxtac_guardian";
    public static final String ALARM = "maxtac_alarm";
    public static final int GUARDIAN_ID = 1001;
    public static final int ALARM_ID = 1002;
    private static final long AGE = 120_000L;
    private static final long TIMEOUT = 3000L;

    public interface Callback {
        void done(boolean ok, String detail);
    }

    private final Context ctx;
    private final NotificationManager manager;

    public NotifyController(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.manager = (NotificationManager) this.ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        channels();
    }

    public void channels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || manager == null) {
            return;
        }
        NotificationChannel guardian = new NotificationChannel(
                GUARDIAN,
                Lang.text(ctx, R.string.notif_channel_guardian),
                NotificationManager.IMPORTANCE_LOW
        );
        guardian.setShowBadge(false);
        manager.createNotificationChannel(guardian);

        NotificationChannel alarm = new NotificationChannel(
                ALARM,
                Lang.text(ctx, R.string.notif_channel_alarm),
                NotificationManager.IMPORTANCE_HIGH
        );
        alarm.setSound(null, null);
        alarm.enableVibration(true);
        alarm.setBypassDnd(true);
        alarm.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(alarm);
    }

    public Notification guardian(String keyword) {
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                ctx, 1, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stop = new Intent(ctx, GuardianService.class);
        stop.setAction(GuardianService.STOP);
        PendingIntent stopPi = PendingIntent.getService(
                ctx, 2, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        channels();
        return new NotificationCompat.Builder(ctx, GUARDIAN)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(Lang.text(ctx, R.string.notif_guard_title))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, Lang.text(ctx, R.string.notif_guard_stop), stopPi)
                .build();
    }

    public void alarm(String keyword) {
        if (manager == null) {
            return;
        }
        channels();
        Intent full = new Intent(ctx, AlarmActivity.class);
        full.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        full.putExtra(AlarmActivity.WORD, keyword);
        PendingIntent fullPi = PendingIntent.getActivity(
                ctx, 3, full, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent cancel = new Intent(ctx, WidgetService.class);
        cancel.setAction(WidgetService.CANCEL);
        PendingIntent cancelPi = PendingIntent.getBroadcast(
                ctx, 4, cancel, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification notif = new NotificationCompat.Builder(ctx, ALARM)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(Lang.text(ctx, R.string.notif_alarm_title, keyword))
                .setContentText(Lang.text(ctx, R.string.notif_alarm_text))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setFullScreenIntent(fullPi, true)
                .setContentIntent(fullPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, Lang.text(ctx, R.string.notif_alarm_cancel), cancelPi)
                .build();

        manager.notify(ALARM_ID, notif);
    }

    public void clear() {
        if (manager != null) {
            manager.cancel(ALARM_ID);
        }
    }

    public void sms(String raw, Callback cb) {
        List<String> list = phones(raw);
        if (list.isEmpty()) {
            if (cb != null) {
                cb.done(false, Lang.text(ctx, R.string.sms_no_phone));
            }
            return;
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            if (cb != null) {
                cb.done(false, Lang.text(ctx, R.string.sms_no_perm));
            }
            return;
        }

        locate(loc -> send(list, loc, cb));
    }

    @SuppressLint("MissingPermission")
    private void locate(Locate cb) {
        boolean fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);

        if ((!fine && !coarse) || lm == null) {
            cb.hit(null);
            return;
        }

        Location best = latest(lm);
        long now = System.currentTimeMillis();
        if (best != null && (now - best.getTime()) <= AGE) {
            cb.hit(best);
            return;
        }

        String provider = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                ? LocationManager.GPS_PROVIDER
                : (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                ? LocationManager.NETWORK_PROVIDER : null);
        if (provider == null) {
            cb.hit(best);
            return;
        }

        final boolean[] settled = new boolean[]{false};
        final CancellationSignal signal = new CancellationSignal();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable timeout = () -> {
            if (!settled[0]) {
                settled[0] = true;
                signal.cancel();
                cb.hit(best);
            }
        };
        handler.postDelayed(timeout, TIMEOUT);

        try {
            LocationManagerCompat.getCurrentLocation(
                    lm,
                    provider,
                    signal,
                    ContextCompat.getMainExecutor(ctx),
                    fresh -> {
                        if (!settled[0]) {
                            settled[0] = true;
                            handler.removeCallbacks(timeout);
                            cb.hit(fresh != null ? fresh : best);
                        }
                    }
            );
        } catch (Exception err) {
            if (!settled[0]) {
                settled[0] = true;
                handler.removeCallbacks(timeout);
                cb.hit(best);
            }
        }
    }

    @SuppressLint("MissingPermission")
    private Location latest(LocationManager lm) {
        Location gps = known(lm, LocationManager.GPS_PROVIDER);
        Location net = known(lm, LocationManager.NETWORK_PROVIDER);
        if (gps == null) {
            return net;
        }
        if (net == null) {
            return gps;
        }
        return gps.getTime() >= net.getTime() ? gps : net;
    }

    @SuppressLint("MissingPermission")
    private Location known(LocationManager lm, String provider) {
        try {
            return lm.getLastKnownLocation(provider);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void send(List<String> list, Location loc, Callback cb) {
        String body;
        if (loc != null) {
            body = String.format(
                    Locale.US,
                    Lang.text(ctx, R.string.sms_body_loc),
                    loc.getLatitude(),
                    loc.getLongitude()
            );
        } else {
            body = Lang.text(ctx, R.string.sms_body_plain);
        }

        try {
            SmsManager sms = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? ctx.getSystemService(SmsManager.class)
                    : SmsManager.getDefault();
            if (sms == null) {
                if (cb != null) {
                    cb.done(false, Lang.text(ctx, R.string.sms_unsupported));
                }
                return;
            }
            ArrayList<String> parts = sms.divideMessage(body);
            for (String phone : list) {
                sms.sendMultipartTextMessage(phone, null, parts, null, null);
            }
            if (cb != null) {
                String gps = Lang.text(ctx, loc != null ? R.string.sms_with_gps : R.string.sms_no_gps);
                cb.done(true, Lang.text(ctx, R.string.sms_sent, list.size(), gps));
            }
        } catch (Exception err) {
            if (cb != null) {
                cb.done(false, Lang.text(ctx, R.string.sms_failed, err.getMessage()));
            }
        }
    }

    private static List<String> phones(String raw) {
        List<String> list = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return list;
        }
        String[] parts = raw.split("[,;\\s]+");
        for (String p : parts) {
            String clean = p.trim();
            if (!clean.isEmpty()) {
                list.add(clean);
            }
        }
        return list;
    }

    private interface Locate {
        void hit(Location loc);
    }
}
