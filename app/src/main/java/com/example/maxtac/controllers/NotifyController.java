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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class NotifyController {

    public static final String CHANNEL_GUARDIAN = "maxtac_guardian";
    public static final String CHANNEL_ALARM = "maxtac_alarm";
    public static final int ID_GUARDIAN = 1001;
    public static final int ID_ALARM = 1002;
    private static final long MAX_LOC_AGE_MS = 120_000L;
    private static final long LOC_TIMEOUT_MS = 3000L;

    public interface SmsCallback {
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
                CHANNEL_GUARDIAN,
                ctx.getString(R.string.notif_channel_guardian),
                NotificationManager.IMPORTANCE_LOW
        );
        guardian.setShowBadge(false);
        manager.createNotificationChannel(guardian);

        NotificationChannel alarm = new NotificationChannel(
                CHANNEL_ALARM,
                ctx.getString(R.string.notif_channel_alarm),
                NotificationManager.IMPORTANCE_HIGH
        );
        alarm.setSound(null, null);
        alarm.enableVibration(true);
        alarm.setBypassDnd(true);
        alarm.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(alarm);
    }

    public Notification guardian(String keyword) {
        Intent openIntent = new Intent(ctx, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                ctx, 1, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(ctx, GuardianService.class);
        stopIntent.setAction(GuardianService.ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                ctx, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(ctx, CHANNEL_GUARDIAN)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Max Tac đang bảo vệ")
                .setContentText("Mật mã: " + keyword + " - Bấm TẮT NGAY trước khi vào thi")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "TẮT NGAY", stopPi)
                .build();
    }

    public void alarm(String keyword) {
        if (manager == null) {
            return;
        }
        Intent fullIntent = new Intent(ctx, AlarmActivity.class);
        fullIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        fullIntent.putExtra(AlarmActivity.EXTRA_WORD, keyword);
        PendingIntent fullPi = PendingIntent.getActivity(
                ctx, 3, fullIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification notif = new NotificationCompat.Builder(ctx, CHANNEL_ALARM)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("KHẨN CẤP: Phát hiện \"" + keyword + "\"")
                .setContentText("Chạm để mở màn hình hủy hoặc dừng báo động")
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setFullScreenIntent(fullPi, true)
                .setContentIntent(fullPi)
                .build();

        manager.notify(ID_ALARM, notif);
    }

    public void clearAlarm() {
        if (manager != null) {
            manager.cancel(ID_ALARM);
        }
    }

    public void sms(String rawPhones, SmsCallback cb) {
        List<String> phones = parsePhones(rawPhones);
        if (phones.isEmpty()) {
            if (cb != null) {
                cb.done(false, "Chưa cài số điện thoại SOS");
            }
            return;
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS)
                != PackageManager.PERMISSION_GRANTED) {
            if (cb != null) {
                cb.done(false, "Thiếu quyền gửi SMS");
            }
            return;
        }

        locate(loc -> sendAll(phones, loc, cb));
    }

    @SuppressLint("MissingPermission")
    private void locate(LocationResult cb) {
        boolean fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);

        if ((!fine && !coarse) || lm == null) {
            cb.onLocation(null);
            return;
        }

        Location best = latestKnown(lm);
        long now = System.currentTimeMillis();
        if (best != null && (now - best.getTime()) <= MAX_LOC_AGE_MS) {
            cb.onLocation(best);
            return;
        }

        String provider = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                ? LocationManager.GPS_PROVIDER
                : (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                ? LocationManager.NETWORK_PROVIDER : null);
        if (provider == null) {
            cb.onLocation(best);
            return;
        }

        final boolean[] settled = new boolean[]{false};
        final CancellationSignal signal = new CancellationSignal();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable timeout = () -> {
            if (!settled[0]) {
                settled[0] = true;
                signal.cancel();
                cb.onLocation(best);
            }
        };
        handler.postDelayed(timeout, LOC_TIMEOUT_MS);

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
                            cb.onLocation(fresh != null ? fresh : best);
                        }
                    }
            );
        } catch (Exception err) {
            if (!settled[0]) {
                settled[0] = true;
                handler.removeCallbacks(timeout);
                cb.onLocation(best);
            }
        }
    }

    @SuppressLint("MissingPermission")
    private Location latestKnown(LocationManager lm) {
        Location gps = safeLastKnown(lm, LocationManager.GPS_PROVIDER);
        Location net = safeLastKnown(lm, LocationManager.NETWORK_PROVIDER);
        if (gps == null) {
            return net;
        }
        if (net == null) {
            return gps;
        }
        return gps.getTime() >= net.getTime() ? gps : net;
    }

    @SuppressLint("MissingPermission")
    private Location safeLastKnown(LocationManager lm, String provider) {
        try {
            return lm.getLastKnownLocation(provider);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void sendAll(List<String> phones, Location loc, SmsCallback cb) {
        String body;
        if (loc != null) {
            body = String.format(
                    Locale.US,
                    "KHẨN CẤP! Max-Tac phát hiện tín hiệu cầu cứu! Vị trí: https://maps.google.com/?q=%.6f,%.6f",
                    loc.getLatitude(),
                    loc.getLongitude()
            );
        } else {
            body = "KHẨN CẤP! Max-Tac phát hiện tín hiệu cầu cứu! (Chưa lấy được tọa độ GPS)";
        }

        try {
            SmsManager sms = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? ctx.getSystemService(SmsManager.class)
                    : SmsManager.getDefault();
            if (sms == null) {
                if (cb != null) {
                    cb.done(false, "Thiết bị không hỗ trợ SMS");
                }
                return;
            }
            ArrayList<String> parts = sms.divideMessage(body);
            for (String phone : phones) {
                sms.sendMultipartTextMessage(phone, null, parts, null, null);
            }
            if (cb != null) {
                cb.done(true, "Đã gửi SMS SOS tới " + phones.size() + " số"
                        + (loc != null ? " (kèm GPS)" : " (chưa có GPS)"));
            }
        } catch (Exception err) {
            if (cb != null) {
                cb.done(false, "Gửi SMS thất bại: " + err.getMessage());
            }
        }
    }

    private static List<String> parsePhones(String raw) {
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

    private interface LocationResult {
        void onLocation(Location loc);
    }
}
