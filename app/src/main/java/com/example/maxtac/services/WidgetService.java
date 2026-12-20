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
import com.example.maxtac.utils.Lang;

public final class WidgetService extends AppWidgetProvider {

    public static final String STOP = "com.example.maxtac.ACTION_WIDGET_STOP";
    public static final String CANCEL = "com.example.maxtac.ACTION_WIDGET_CANCEL";

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) {
            render(ctx, mgr, id);
        }
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        super.onReceive(ctx, intent);
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (CANCEL.equals(action)) {
            cancel(ctx);
            refresh(ctx);
        } else if (STOP.equals(action)) {
            cancel(ctx);
            GuardianService.stop(ctx);
            refresh(ctx);
        }
    }

    private static void cancel(Context ctx) {
        AlarmController.halt();
        new NotifyController(ctx).clear();
        Intent close = new Intent(AlarmActivity.STOP);
        close.setPackage(ctx.getPackageName());
        ctx.sendBroadcast(close);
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

    private static void render(Context ctx, AppWidgetManager mgr, int id) {
        boolean ringing = AlarmController.ringing();
        boolean armed = GuardianService.running() || ringing;
        int white = ContextCompat.getColor(ctx, R.color.white);
        int dark = ContextCompat.getColor(ctx, R.color.brand_dark);
        int primary = ContextCompat.getColor(ctx, R.color.text_primary);

        RemoteViews views = new RemoteViews(ctx.getPackageName(), R.layout.activity_widget);
        views.setInt(R.id.widgetRoot, "setBackgroundResource", R.drawable.bg_widget_idle);
        views.setImageViewResource(
                R.id.widgetDot,
                armed ? R.drawable.dot_armed : R.drawable.dot_idle
        );
        views.setTextViewText(
                R.id.widgetTitle,
                Lang.text(ctx, ringing ? R.string.widget_threat : (armed ? R.string.widget_active : R.string.widget_inactive))
        );
        views.setTextColor(R.id.widgetTitle, primary);

        views.setTextViewText(
                R.id.widgetToggleText,
                Lang.text(ctx, ringing ? R.string.widget_cancel : (armed ? R.string.widget_off : R.string.widget_on))
        );
        views.setTextColor(R.id.widgetToggleText, armed ? dark : white);
        views.setInt(R.id.widgetToggleIcon, "setColorFilter", armed ? dark : white);
        views.setInt(
                R.id.widgetToggle,
                "setBackgroundResource",
                armed ? R.drawable.bg_btn_off : R.drawable.bg_btn_on
        );

        PendingIntent togglePi;
        if (ringing) {
            Intent intent = new Intent(ctx, WidgetService.class);
            intent.setAction(CANCEL);
            togglePi = PendingIntent.getBroadcast(
                    ctx,
                    100,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        } else if (armed) {
            Intent intent = new Intent(ctx, WidgetService.class);
            intent.setAction(STOP);
            togglePi = PendingIntent.getBroadcast(
                    ctx,
                    101,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        } else {
            Intent intent = new Intent(ctx, WidgetActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            togglePi = PendingIntent.getActivity(
                    ctx,
                    102,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        }
        views.setOnClickPendingIntent(R.id.widgetToggle, togglePi);

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                ctx,
                103,
                open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        views.setOnClickPendingIntent(R.id.widgetInfo, openPi);

        mgr.updateAppWidget(id, views);
    }
}
