package com.example.maxtac.services;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import androidx.core.content.ContextCompat;

import com.example.maxtac.AlarmActivity;
import com.example.maxtac.MainActivity;
import com.example.maxtac.R;
import com.example.maxtac.WidgetActivity;
import com.example.maxtac.controllers.AlarmController;
import com.example.maxtac.controllers.NotifyController;

public final class WidgetService extends AppWidgetProvider {

    public static final String ACTION_WIDGET_STOP = "com.example.maxtac.ACTION_WIDGET_STOP";

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) {
            render(ctx, mgr, id);
        }
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        super.onReceive(ctx, intent);
        if (intent != null && ACTION_WIDGET_STOP.equals(intent.getAction())) {
            AlarmController.stopAll();
            new NotifyController(ctx).clearAlarm();
            Intent closeAlarm = new Intent(AlarmActivity.ACTION_STOP_ALARM);
            closeAlarm.setPackage(ctx.getPackageName());
            ctx.sendBroadcast(closeAlarm);
            GuardianService.stop(ctx);
            refresh(ctx);
        }
    }

    public static void refresh(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        if (mgr == null) {
            return;
        }
        ComponentName name = new ComponentName(ctx, WidgetService.class);
        int[] ids = mgr.getAppWidgetIds(name);
        if (ids != null && ids.length > 0) {
            for (int id : ids) {
                render(ctx, mgr, id);
            }
        }
    }

    private static void render(Context ctx, AppWidgetManager mgr, int widgetId) {
        boolean ringing = AlarmController.isRinging();
        boolean armed = GuardianService.running() || ringing;
        int white = ContextCompat.getColor(ctx, R.color.white);
        int dark = ContextCompat.getColor(ctx, R.color.brand_dark);
        int primary = ContextCompat.getColor(ctx, R.color.text_primary);

        RemoteViews views = new RemoteViews(ctx.getPackageName(), R.layout.activity_widget);
        views.setInt(
                R.id.widgetRoot,
                "setBackgroundResource",
                armed ? R.drawable.bg_widget_armed : R.drawable.bg_widget_idle
        );
        views.setImageViewResource(
                R.id.widgetDot,
                armed ? R.drawable.dot_armed : R.drawable.dot_idle
        );
        views.setTextViewText(
                R.id.widgetTitle,
                ringing ? "PHÁT HIỆN MỐI ĐE DỌA" : (armed ? "ĐANG HOẠT ĐỘNG" : "KHÔNG HOẠT ĐỘNG")
        );
        views.setTextColor(R.id.widgetTitle, armed ? white : primary);

        views.setTextViewText(R.id.widgetToggleText, ringing ? "HỦY" : (armed ? "TẮT" : "BẬT"));
        views.setTextColor(R.id.widgetToggleText, armed ? dark : white);
        views.setInt(R.id.widgetToggleIcon, "setColorFilter", armed ? dark : white);
        views.setInt(
                R.id.widgetToggle,
                "setBackgroundResource",
                armed ? R.drawable.bg_btn_off : R.drawable.bg_btn_on
        );

        PendingIntent togglePi;
        if (armed) {
            Intent stopIntent = new Intent(ctx, WidgetService.class);
            stopIntent.setAction(ACTION_WIDGET_STOP);
            togglePi = PendingIntent.getBroadcast(
                    ctx,
                    101,
                    stopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        } else {
            Intent startIntent = new Intent(ctx, WidgetActivity.class);
            startIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            togglePi = PendingIntent.getActivity(
                    ctx,
                    102,
                    startIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        }
        views.setOnClickPendingIntent(R.id.widgetToggle, togglePi);

        Intent openIntent = new Intent(ctx, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                ctx,
                103,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        views.setOnClickPendingIntent(R.id.widgetInfo, openPi);

        mgr.updateAppWidget(widgetId, views);
    }
}
